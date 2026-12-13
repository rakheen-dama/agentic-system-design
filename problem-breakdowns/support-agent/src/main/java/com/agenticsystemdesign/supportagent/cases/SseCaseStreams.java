package com.agenticsystemdesign.supportagent.cases;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Component 3, the HTTP side of the case event log: a case's history and live updates as Server-Sent Events.
 *
 * <p>Guarantee: <b>a client that reconnects with {@code Last-Event-ID} misses nothing</b>: it gets every committed
 * event after that id, in seq order, once each, then live ones. What makes it hold:
 * <ul>
 *   <li>an event's SSE id is its seq, and seq order is commit order ({@link JdbcCaseEventLog});</li>
 *   <li>the stream subscribes to {@link LiveStream} <em>before</em> it replays, so an event committed meanwhile is in
 *       the replay or wakes the stream afterwards; a wake-up only means "read the log after your cursor", so an
 *       event can't be sent twice or skipped;</li>
 *   <li>reply deltas carry no id: they are a preview, and on reconnect the committed {@code agent.message} replaces
 *       them.</li>
 * </ul>
 * One virtual thread per stream does all the sending. Whoever wakes it only queues a signal, so a slow client never
 * slows a case down; a client too slow to drain its queue loses the stream and resumes from {@code Last-Event-ID}.
 * Customers' streams carry CUSTOMER events only; reps' carry INTERNAL ones too (tool calls, results, compaction).
 *
 * <p>Same pattern as engineering-with-spring-boot's real-time-updates, episode 4 ({@code ResumableSse}).
 */
@Component
class SseCaseStreams implements CaseStreams {

    static final Duration HEARTBEAT = Duration.ofSeconds(15);
    static final Duration MAX_LIFETIME = Duration.ofMinutes(30);
    static final int MAX_QUEUED = 1024;

    private final CaseEventLog log;
    private final LiveStream live;
    private final Set<Stream> open = ConcurrentHashMap.newKeySet();

    SseCaseStreams(CaseEventLog log, LiveStream live) {
        this.log = log;
        this.live = live;
    }

    @Override
    public SseEmitter open(String caseId, Long lastEventId, boolean includeInternal, java.time.Instant notAfter) {
        // A stream lasts until the token that opened it expires, and never more than MAX_LIFETIME: reconnecting is
        // cheap (Last-Event-ID), and a revoked or expired credential stops reading within that bound.
        Duration untilExpiry = Duration.between(java.time.Instant.now(), notAfter);
        Duration lifetime = untilExpiry.compareTo(MAX_LIFETIME) < 0 ? untilExpiry : MAX_LIFETIME;
        var emitter = new SseEmitter(Math.max(1000, lifetime.toMillis()));
        var stream = new Stream(caseId, lastEventId == null ? 0 : lastEventId, includeInternal, emitter);
        LiveStream.Subscription subscription = live.subscribe(caseId, stream); // 1. subscribe...
        open.add(stream);
        emitter.onCompletion(stream::stop);
        emitter.onTimeout(stream::stop);
        emitter.onError(e -> stream.stop());
        Thread.ofVirtual().name("sse-" + caseId).start(() -> stream.run(subscription)); // 2. ...then replay, forward
        return emitter;
    }

    /** On shutdown (a deploy) streams end at once instead of holding it up; clients resume from Last-Event-ID. */
    @EventListener(ContextClosedEvent.class)
    void endAll() {
        open.forEach(Stream::stop);
    }

    /** What wakes a stream's thread. */
    private sealed interface Signal { }

    private record Committed(long seq) implements Signal { }

    private record Delta(int turn, String text) implements Signal { }

    private record DeltaReset(int turn) implements Signal { }

    private record Stop() implements Signal { }

    private final class Stream implements LiveStream.Listener {

        private final String caseId;
        private final boolean includeInternal;
        private final SseEmitter emitter;
        private final BlockingQueue<Signal> signals = new ArrayBlockingQueue<>(MAX_QUEUED);
        private volatile boolean closed;
        private long cursor; // the last seq read from the log; only the stream's thread touches it

        Stream(String caseId, long after, boolean includeInternal, SseEmitter emitter) {
            this.caseId = caseId;
            this.cursor = after;
            this.includeInternal = includeInternal;
            this.emitter = emitter;
        }

        // ── Listener: called on the writer's thread, so it only queues ─────────────────────────────────────────

        @Override
        public void delta(int turn, String text) {
            enqueue(new Delta(turn, text));
        }

        @Override
        public void deltaReset(int turn) {
            enqueue(new DeltaReset(turn));
        }

        @Override
        public void committed(long seq) {
            enqueue(new Committed(seq));
        }

        private void enqueue(Signal signal) {
            if (!signals.offer(signal)) {
                closed = true; // the client can't keep up: end the stream, it resumes from Last-Event-ID
                throw new IllegalStateException("stream of " + caseId + " is full"); // the hub drops this listener
            }
        }

        void stop() {
            closed = true;
            signals.offer(new Stop());
        }

        // ── The stream's own thread ────────────────────────────────────────────────────────────────────────────

        void run(LiveStream.Subscription subscription) {
            try (subscription) {
                emitter.send(SseEmitter.event().reconnectTime(1000)); // flushes the headers: the stream is open
                catchUp();
                while (!closed) {
                    switch (signals.poll(HEARTBEAT.toMillis(), TimeUnit.MILLISECONDS)) {
                        case null -> emitter.send(SseEmitter.event().comment("keep-alive"));
                        case Committed c when c.seq() > cursor -> catchUp();
                        case Committed c -> { } // already read
                        case Delta d -> emitter.send(SseEmitter.event().name("delta")
                                .data(Map.of("turn", d.turn(), "text", d.text()), MediaType.APPLICATION_JSON));
                        case DeltaReset r -> emitter.send(SseEmitter.event().name("delta.reset")
                                .data(Map.of("turn", r.turn()), MediaType.APPLICATION_JSON));
                        case Stop s -> { }
                    }
                }
                emitter.complete();
            } catch (IOException | IllegalStateException e) {
                // The client went away or the emitter already ended: the subscription closes, nothing else to do.
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                emitter.complete();
            } catch (RuntimeException e) {
                // The log couldn't be read (say, the database blinked). End the stream rather than leave it silent:
                // the client reconnects with Last-Event-ID and misses nothing.
                emitter.complete();
            } finally {
                open.remove(this);
            }
        }

        /** Sends every event committed after the cursor, each with its seq as the SSE id. */
        private void catchUp() throws IOException {
            for (CaseEvent e : log.after(caseId, cursor, includeInternal)) {
                emitter.send(SseEmitter.event().id(Long.toString(e.seq())).name(e.type().wire())
                        .data(EventView.of(e), MediaType.APPLICATION_JSON));
                cursor = e.seq();
            }
        }
    }
}
