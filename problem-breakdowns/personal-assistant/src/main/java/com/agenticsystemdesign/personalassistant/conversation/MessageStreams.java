package com.agenticsystemdesign.personalassistant.conversation;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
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
import tools.jackson.databind.JsonNode;

/**
 * Component 1, the HTTP side of the event log: a user's conversation as Server-Sent Events.
 *
 * <p>Guarantee: <b>a client that reconnects with {@code Last-Event-ID} misses nothing</b>: every committed event after
 * that id, in seq order, once each, then live ones. The stream subscribes to the {@link LiveStream} <em>before</em> it
 * replays, so an event committed meanwhile is in the replay or wakes it afterwards; a wake-up only means "read the log
 * after your cursor". Reply deltas carry no id: they are a preview, replaced by the committed message on reconnect.
 * A stream ends when the token that opened it expires, or after 30 minutes; the client resumes from its last id.
 *
 * <p>One virtual thread per stream sends everything; whoever wakes it only queues, so a slow client never slows a task.
 */
@Component
class MessageStreams {

    static final Duration HEARTBEAT = Duration.ofSeconds(15);
    static final Duration MAX_LIFETIME = Duration.ofMinutes(30);
    static final int MAX_QUEUED = 1024;

    /** An event as the client sees it ({@code data:} of an SSE event whose id is the seq). */
    record EventView(long seq, String type, String taskId, JsonNode payload, Instant createdAt) { }

    private final LiveStream live;
    private final Set<Stream> open = ConcurrentHashMap.newKeySet();

    MessageStreams(LiveStream live) {
        this.live = live;
    }

    SseEmitter open(String userId, EventLog log, long after, Instant notAfter) {
        Duration untilExpiry = Duration.between(Instant.now(), notAfter);
        Duration lifetime = untilExpiry.compareTo(MAX_LIFETIME) < 0 ? untilExpiry : MAX_LIFETIME;
        var emitter = new SseEmitter(Math.max(1000, lifetime.toMillis()));
        var stream = new Stream(log, after, emitter);
        LiveStream.Subscription subscription = live.subscribe(userId, stream); // 1. subscribe...
        open.add(stream);
        emitter.onCompletion(stream::stop);
        emitter.onTimeout(stream::stop);
        emitter.onError(e -> stream.stop());
        Thread.ofVirtual().name("sse-" + userId).start(() -> stream.run(subscription)); // 2. ...then replay
        return emitter;
    }

    /** On shutdown streams end at once; clients resume from Last-Event-ID. */
    @EventListener(ContextClosedEvent.class)
    void endAll() {
        open.forEach(Stream::stop);
    }

    private sealed interface Signal { }

    private record Committed(long seq) implements Signal { }

    private record Delta(String taskId, String text) implements Signal { }

    private record DeltaReset(String taskId) implements Signal { }

    private record Stop() implements Signal { }

    private final class Stream implements LiveStream.Listener {

        private final EventLog log;
        private final SseEmitter emitter;
        private final BlockingQueue<Signal> signals = new ArrayBlockingQueue<>(MAX_QUEUED);
        private volatile boolean closed;
        private long cursor; // the last seq sent; only the stream's thread touches it

        Stream(EventLog log, long after, SseEmitter emitter) {
            this.log = log;
            this.cursor = after;
            this.emitter = emitter;
        }

        @Override
        public void delta(String taskId, String text) {
            enqueue(new Delta(taskId, text));
        }

        @Override
        public void deltaReset(String taskId) {
            enqueue(new DeltaReset(taskId));
        }

        @Override
        public void committed(long seq) {
            enqueue(new Committed(seq));
        }

        private void enqueue(Signal signal) {
            if (!signals.offer(signal)) {
                closed = true; // the client can't keep up: end the stream, it resumes from Last-Event-ID
                throw new IllegalStateException("stream is full"); // the hub drops this listener
            }
        }

        void stop() {
            closed = true;
            signals.offer(new Stop());
        }

        void run(LiveStream.Subscription subscription) {
            try (subscription) {
                emitter.send(SseEmitter.event().reconnectTime(1000)); // flushes the headers: the stream is open
                catchUp();
                while (!closed) {
                    switch (signals.poll(HEARTBEAT.toMillis(), TimeUnit.MILLISECONDS)) {
                        case null -> emitter.send(SseEmitter.event().comment("keep-alive"));
                        case Committed c when c.seq() > cursor -> catchUp();
                        case Committed c -> { } // already sent
                        case Delta d -> emitter.send(SseEmitter.event().name("delta")
                                .data(Map.of("taskId", d.taskId(), "text", d.text()), MediaType.APPLICATION_JSON));
                        case DeltaReset r -> emitter.send(SseEmitter.event().name("delta_reset")
                                .data(Map.of("taskId", r.taskId()), MediaType.APPLICATION_JSON));
                        case Stop s -> { }
                    }
                }
                emitter.complete();
            } catch (IOException | IllegalStateException e) {
                // the client went away or the emitter already ended: the subscription closes
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                emitter.complete();
            } catch (RuntimeException e) {
                emitter.complete(); // the log couldn't be read: end rather than go silent; the client resumes
            } finally {
                open.remove(this);
            }
        }

        private void catchUp() throws IOException {
            for (Event e : log.after(cursor)) {
                emitter.send(SseEmitter.event().id(Long.toString(e.seq())).name(e.type().wire())
                        .data(new EventView(e.seq(), e.type().wire(), e.taskId(), e.payload(), e.createdAt()),
                                MediaType.APPLICATION_JSON));
                cursor = e.seq();
            }
        }
    }
}
