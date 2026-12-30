package com.agenticsystemdesign.workflows;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import tools.jackson.databind.json.JsonMapper;

/** Stands in for Ollama on 127.0.0.1: answers what a test tells it to, and keeps what it was sent. */
public final class ModelServer implements AutoCloseable {

    /** @param everyMs above 0: after the headers a blank every so many ms, and never the reply */
    public record Reply(int status, String body, long everyMs) { }

    private final HttpServer server;
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
    public final List<String> received = new CopyOnWriteArrayList<>();
    public final AtomicInteger hungUp = new AtomicInteger();

    public ModelServer(Function<String, Reply> answers) throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 50);
        server.setExecutor(threads);
        server.createContext("/", exchange -> {
            String request = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            received.add(request);
            send(exchange, answers.apply(request));
        });
        server.start();
    }

    private void send(HttpExchange exchange, Reply reply) throws IOException {
        try (exchange) {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            byte[] body = reply.body().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(reply.status(), reply.everyMs() > 0 ? 0 : body.length);
            while (reply.everyMs() > 0) {
                exchange.getResponseBody().write(' ');
                exchange.getResponseBody().flush();
                Thread.sleep(reply.everyMs());
            }
            exchange.getResponseBody().write(body);
        } catch (IOException e) {
            hungUp.incrementAndGet();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public static Reply says(String text) {
        return new Reply(200, JsonMapper.shared().writeValueAsString(Map.of("model", "m", "done", true,
                "done_reason", "stop", "prompt_eval_count", 100, "eval_count", 10,
                "message", Map.of("role", "assistant", "content", text))), 0);
    }

    public static Reply fails(int status, String text) {
        return new Reply(status, JsonMapper.shared().writeValueAsString(Map.of("error", text)), 0);
    }

    /** Sends its headers, and then a blank every so many ms, for ever. */
    public static Reply neverEnds(long everyMs) {
        return new Reply(200, "", everyMs);
    }

    @Override
    public void close() {
        server.stop(0);
        threads.shutdownNow();
    }
}
