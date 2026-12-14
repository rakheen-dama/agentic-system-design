package com.agenticsystemdesign.personalassistant.support;

import static org.assertj.core.api.Assertions.assertThat;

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
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

/** A real HTTP client reading {@code text/event-stream} into frames on its own thread. */
public final class SseClient implements AutoCloseable {

    /** One SSE event as the client saw it; {@code id} is null when it had none (a delta). */
    public record Frame(String id, String event, String data) {

        public boolean committed() {
            return id != null;
        }
    }

    private final HttpClient client = HttpClient.newHttpClient();
    private final BlockingQueue<Frame> incoming = new LinkedBlockingQueue<>();

    public SseClient(URI uri, String bearer, Long lastEventId) throws Exception {
        var request = HttpRequest.newBuilder(uri).header("Authorization", bearer)
                .header("Accept", "text/event-stream");
        if (lastEventId != null) {
            request.header("Last-Event-ID", lastEventId.toString());
        }
        HttpResponse<InputStream> response = client.send(request.build(), HttpResponse.BodyHandlers.ofInputStream());
        assertThat(response.statusCode()).isEqualTo(200);
        Thread.ofVirtual().start(() -> read(response.body()));
    }

    /** The next {@code n} committed events (frames with an id), skipping deltas. */
    public List<Frame> committed(int n) throws InterruptedException {
        List<Frame> frames = new ArrayList<>();
        while (frames.size() < n) {
            frames.add(next(Frame::committed));
        }
        return frames;
    }

    /** The next frame that matches, failing after ten seconds. */
    public Frame next(Predicate<Frame> wanted) throws InterruptedException {
        while (true) {
            Frame f = incoming.poll(10, TimeUnit.SECONDS);
            assertThat(f).as("an SSE event within 10 s").isNotNull();
            if (wanted.test(f)) {
                return f;
            }
        }
    }

    /** No committed event arrives within the time. */
    public void assertNothingMoreWithin(long millis) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis);
        for (long left = millis; left > 0; left = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())) {
            Frame f = incoming.poll(left, TimeUnit.MILLISECONDS);
            assertThat(f == null || !f.committed()).as("no extra event: %s", f).isTrue();
        }
    }

    private void read(InputStream body) {
        try (var lines = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8))) {
            String id = null, event = null, data = null;
            for (String line = lines.readLine(); line != null; line = lines.readLine()) {
                if (line.isEmpty()) {
                    if (data != null) {
                        incoming.add(new Frame(id, event, data));
                    }
                    id = event = data = null;
                } else if (!line.startsWith(":")) {
                    int colon = line.indexOf(':');
                    String field = colon < 0 ? line : line.substring(0, colon);
                    String value = colon < 0 ? "" : line.substring(colon + 1).stripLeading();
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
