package com.agenticsystemdesign.supportagent.cases;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.agenticsystemdesign.supportagent.identity.Role;
import com.agenticsystemdesign.supportagent.identity.TokenService;
import com.agenticsystemdesign.supportagent.support.SupportTestSupport;
import com.agenticsystemdesign.supportagent.support.fakes.WebFakes;
import com.jayway.jsonpath.JsonPath;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import tools.jackson.databind.json.JsonMapper;

/**
 * Component 3: the stream is a view over the case's event log. Event ids are seqs, so a client that drops and
 * reconnects with {@code Last-Event-ID} gets exactly what it missed; reply deltas are a preview with no id.
 */
@Import(WebFakes.class)
class CaseStreamTest extends SupportTestSupport {

    @Autowired CaseEventLog log;
    @Autowired LiveStream live;
    @Autowired TokenService tokens;
    @Autowired JsonMapper json;

    @Test
    void aClientThatReconnectsWithLastEventIdMissesNothing() throws Exception {
        TestCustomer dana = newCustomer();
        String customer = "Bearer " + tokens.mint(dana.id(), Role.CUSTOMER);
        String rep = "Bearer " + tokens.mint("rep-sam", Role.REP);

        // Seq 1: Dana's message (through the endpoint). Seqs 2-4: an AI turn with one tool call, then the reply.
        String caseId = JsonPath.read(http().perform(post("/messages").header("Authorization", customer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"client_message_id\":\"m1\",\"text\":\"My order arrived damaged.\"}"))
                .andReturn().getResponse().getContentAsString(), "$.case_id");
        append(caseId, EventType.TOOL_REQUEST, "t1/s1/call", Map.of("tool", "get_order"));
        append(caseId, EventType.TOOL_RESULT, "t1/s1/result", Map.of("tool", "get_order", "status", "OK"));
        append(caseId, EventType.AGENT_MESSAGE, "t1/reply", Map.of("text", "Which item was damaged?"));

        try (var repStream = new SseClient(uri(caseId, "/rep/cases/"), rep, null)) {
            var first = new SseClient(uri(caseId, "/cases/"), customer, null);

            // The customer's replay: their own events only, each with its seq as the SSE id.
            assertThat(first.committed(2)).extracting(Frame::id, Frame::event)
                    .containsExactly(tuple("1", "customer.message"), tuple("4", "agent.message"));

            // A reply being generated arrives as deltas, with no id: a preview, not part of the log.
            live.delta(caseId, 2, "The coffee");
            Frame delta = first.next(f -> f.event().equals("delta"));
            assertThat(delta.id()).isNull();
            assertThat(delta.data()).contains("\"turn\":2", "\"text\":\"The coffee\"");

            // The connection drops. Meanwhile the turn goes on: an internal tool call, the reply, a notice, and
            // deltas nobody receives (ephemeral: the committed reply replaces them).
            first.close();
            append(caseId, EventType.TOOL_REQUEST, "t2/s1/call", Map.of("tool", "check_refund"));
            live.delta(caseId, 2, "lost while away");
            append(caseId, EventType.AGENT_MESSAGE, "t2/reply", Map.of("text", "The coffee maker: $49.99."));
            append(caseId, EventType.SYSTEM_NOTICE, "t2/notice", Map.of("code", "INFO", "text", "Saved."));

            // Reconnect from the last id received: exactly what was missed, in order, once each...
            var resumed = new SseClient(uri(caseId, "/cases/"), customer, 4L);
            assertThat(resumed.committed(2)).extracting(Frame::id, Frame::event)
                    .containsExactly(tuple("6", "agent.message"), tuple("7", "system.notice"));

            // ...then live ones, committed events and deltas alike.
            append(caseId, EventType.AGENT_MESSAGE, "t3/reply", Map.of("text", "Shall I refund it?"));
            assertThat(resumed.committed(1)).extracting(Frame::id).containsExactly("8");
            live.delta(caseId, 4, "Done");
            live.deltaReset(caseId, 4);
            assertThat(resumed.next(f -> f.event().startsWith("delta")).event()).isEqualTo("delta");
            assertThat(resumed.next(f -> f.event().startsWith("delta")).event()).isEqualTo("delta.reset");
            assertThat(resumed.seen()).noneMatch(f -> f.data().contains("lost while away"));
            resumed.assertNothingMoreWithin(300);
            resumed.close();

            // The rep's stream carried everything, internal events too, once each, in seq order.
            assertThat(repStream.committed(8)).extracting(Frame::id)
                    .containsExactly("1", "2", "3", "4", "5", "6", "7", "8");
            assertThat(repStream.seen()).extracting(Frame::event).contains("tool.request", "tool.result");
            repStream.assertNothingMoreWithin(300);
        }
    }

    private void append(String caseId, EventType type, String key, Map<String, String> payload) {
        log.append(new EventDraft(caseId, type, type == EventType.AGENT_MESSAGE ? "agent" : "system", key,
                json.valueToTree(payload)));
    }

    private URI uri(String caseId, String prefix) {
        return URI.create("http://127.0.0.1:" + port + prefix + caseId + "/events");
    }

    private static org.assertj.core.groups.Tuple tuple(Object... values) {
        return org.assertj.core.groups.Tuple.tuple(values);
    }

    /** One SSE event as the client saw it. {@code id} is null when the event had no id line. */
    record Frame(String id, String event, String data) {

        boolean isCommitted() {
            return id != null;
        }
    }

    /** A real HTTP client reading {@code text/event-stream} lines into frames on its own thread. */
    static final class SseClient implements AutoCloseable {

        private final HttpClient client = HttpClient.newHttpClient();
        private final BlockingQueue<Frame> incoming = new LinkedBlockingQueue<>();
        private final List<Frame> seen = new CopyOnWriteArrayList<>();

        SseClient(URI uri, String token, Long lastEventId) throws Exception {
            var request = HttpRequest.newBuilder(uri).header("Authorization", token)
                    .header("Accept", MediaType.TEXT_EVENT_STREAM_VALUE);
            if (lastEventId != null) {
                request.header("Last-Event-ID", lastEventId.toString());
            }
            HttpResponse<InputStream> response = client.send(request.build(),
                    HttpResponse.BodyHandlers.ofInputStream());
            assertThat(response.statusCode()).isEqualTo(200);
            Thread.ofVirtual().start(() -> read(response.body()));
        }

        /** The next {@code n} committed events (frames with an id), skipping deltas. */
        List<Frame> committed(int n) throws InterruptedException {
            List<Frame> frames = new ArrayList<>();
            while (frames.size() < n) {
                frames.add(next(Frame::isCommitted));
            }
            return frames;
        }

        /** The next frame that matches, failing after five seconds. */
        Frame next(Predicate<Frame> wanted) throws InterruptedException {
            while (true) {
                Frame f = incoming.poll(5, TimeUnit.SECONDS);
                assertThat(f).as("an SSE event within 5 s").isNotNull();
                if (wanted.test(f)) {
                    return f;
                }
            }
        }

        List<Frame> seen() {
            return List.copyOf(seen);
        }

        /** No committed event arrives within the time (deltas may: they are live). */
        void assertNothingMoreWithin(long millis) throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis);
            for (long left = millis; left > 0; left = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())) {
                Frame f = incoming.poll(left, TimeUnit.MILLISECONDS);
                assertThat(f == null || !f.isCommitted()).as("no duplicate or extra event: %s", f).isTrue();
            }
        }

        private void read(InputStream body) {
            try (var lines = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8))) {
                String id = null, event = null, data = null;
                for (String line = lines.readLine(); line != null; line = lines.readLine()) {
                    if (line.isEmpty()) { // end of an event; a frame with no data (retry:) isn't one
                        if (data != null) {
                            Frame f = new Frame(id, event, data);
                            seen.add(f);
                            incoming.add(f);
                        }
                        id = event = data = null;
                    } else if (!line.startsWith(":")) { // ":..." is a comment (heartbeat)
                        String field = line.contains(":") ? line.substring(0, line.indexOf(':')) : line;
                        String value = line.contains(":") ? line.substring(line.indexOf(':') + 1).stripLeading() : "";
                        switch (field) {
                            case "id" -> id = value;
                            case "event" -> event = value;
                            case "data" -> data = data == null ? value : data + "\n" + value;
                            default -> { }
                        }
                    }
                }
            } catch (IOException e) {
                // closed by the test
            }
        }

        @Override
        public void close() {
            client.shutdownNow();
        }
    }
}
