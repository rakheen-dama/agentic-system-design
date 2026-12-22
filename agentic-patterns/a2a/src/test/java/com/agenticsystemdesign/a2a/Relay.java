package com.agenticsystemdesign.a2a;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Stands between the hall and the kitchen, so that a test sees what passes and can change it. The hall knows the kitchen
 * by this address. With it a test never has to guess how far the two have got.
 */
final class Relay implements AutoCloseable {

    private final HttpServer server;
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
    private final HttpClient http = HttpClient.newHttpClient();
    private final URI kitchen;
    private final List<String> passed = new CopyOnWriteArrayList<>();

    /** Changes the card on its way to the hall. */
    volatile UnaryOperator<ObjectNode> card = card -> card;
    /** Sees every event of a stream with the operation that asked for it, and may change it. */
    volatile Function<Event, String> event = Event::json;

    /** @param number counts the events of this one stream, from 1 */
    record Event(String operation, int number, String json) { }

    Relay(URI kitchen) {
        this.kitchen = kitchen;
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.setExecutor(threads);
        server.createContext("/", this::relay);
        server.start();
    }

    URI url() {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort());
    }

    /** The A2A operations the hall has asked for, in order. */
    List<String> operations() {
        return List.copyOf(passed);
    }

    private void relay(HttpExchange exchange) {
        try (exchange) {
            if (exchange.getRequestMethod().equals("GET")) {
                JsonNode theirs = TwoHouses.get(kitchen.resolve(exchange.getRequestURI().getPath()));
                ObjectNode moved = (ObjectNode) TwoHouses.JSON.readTree(
                        theirs.toString().replace(kitchen.getAuthority(), url().getAuthority()));
                byte[] body = card.apply(moved).toString().getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
                return;
            }
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String operation = TwoHouses.JSON.readTree(body).path("method").asString();
            passed.add(operation);
            HttpResponse<InputStream> answer = http.send(HttpRequest.newBuilder(kitchen.resolve("/a2a"))
                    .header("Content-Type", "application/json").header("A2A-Version", "1.0")
                    .header("Authorization", exchange.getRequestHeaders().getFirst("Authorization"))
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofInputStream());
            exchange.getResponseHeaders().add("Content-Type",
                    answer.headers().firstValue("Content-Type").orElse("text/plain"));
            exchange.sendResponseHeaders(answer.statusCode(), 0);
            pass(operation, answer.body(), exchange.getResponseBody());
        } catch (IOException e) {
            // either side has hung up: closing the exchange tells the other
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void pass(String operation, InputStream from, OutputStream to) throws IOException {
        int events = 0;
        try (BufferedReader lines = new BufferedReader(new InputStreamReader(from, StandardCharsets.UTF_8))) {
            for (String line = lines.readLine(); line != null; line = lines.readLine()) {
                String passedOn = line.startsWith("data: ")
                        ? "data: " + event.apply(new Event(operation, ++events, line.substring(6))) : line;
                to.write((passedOn + "\n").getBytes(StandardCharsets.UTF_8));
                to.flush();
            }
        }
    }

    @Override
    public void close() {
        server.stop(0);
        threads.shutdownNow();
        http.close();
    }
}
