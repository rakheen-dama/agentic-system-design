package com.agenticsystemdesign.a2a;

import com.agenticsystemdesign.a2a.caterer.kitchen.Kitchen;
import com.agenticsystemdesign.a2a.gateway.ModelRequest;
import com.agenticsystemdesign.a2a.gateway.ModelResponse;
import com.agenticsystemdesign.a2a.gateway.ScriptedModel;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;
import org.springframework.boot.web.server.PortInUseException;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The kitchen and the hall as two applications in one JVM. Nothing but HTTP connects them. The kitchen's model is
 * scripted unless a test asks for another, and closing this stops both.
 */
public final class TwoHouses implements AutoCloseable {

    public static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String STAFF = "dev-kitchen-staff";
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    private int catererPort;
    private ConfigurableApplicationContext caterer;
    private Desk desk;
    private final String provider;

    /** Starts the kitchen; the hall follows with {@link #openDesk}. */
    public TwoHouses() {
        this("scripted");
    }

    TwoHouses(String provider) {
        this.provider = provider;
        for (int attempt = 1; ; attempt++) {
            int port = freePort();
            try {
                caterer = startCaterer(port);
                catererPort = port;
                scriptTheModel();
                return;
            } catch (RuntimeException e) { // somebody took the port between our look and our start
                if (attempt == 5 || !isPortInUse(e)) {
                    throw e;
                }
            }
        }
    }

    /** Below the range the OS hands out for outgoing connections, so nothing takes the port during a restart. */
    private static int freePort() {
        while (true) {
            int port = ThreadLocalRandom.current().nextInt(20_000, 32_000);
            try (ServerSocket socket = new ServerSocket()) {
                socket.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), port));
                return port;
            } catch (IOException taken) {
                Thread.onSpinWait();
            }
        }
    }

    private static boolean isPortInUse(Throwable e) {
        return e != null && (e instanceof PortInUseException || isPortInUse(e.getCause()));
    }

    private ConfigurableApplicationContext startCaterer(int port) {
        return start("caterer", port, "--caterer.pace=0s", "--agent.model.provider=" + provider);
    }

    /** The hall, with {@code partner} as the caterer's configured address: the kitchen itself, or something before it. */
    public TwoHouses openDesk(URI partner) {
        desk = anotherDesk(partner);
        return this;
    }

    public TwoHouses openDesk() {
        return openDesk(catererUrl(""));
    }

    /** Immediate shutdown: Boot's graceful default lets a running stream finish first, and nothing would be lost. */
    private static ConfigurableApplicationContext start(String house, int port, String... more) {
        List<String> args = new ArrayList<>(List.of("--spring.profiles.active=" + house, "--server.port=" + port,
                "--agent.budget-usd=0.02", "--server.shutdown=immediate",
                "--spring.main.banner-mode=off"));
        args.addAll(List.of(more));
        return A2aApplication.start(args.toArray(String[]::new));
    }

    /** The menus qwen3.5:4b chose in the probe: the soup, the curry for the vegans, crumble and pears. */
    public static ModelResponse asTheLiveModelDid(ModelRequest request) {
        String prompt = request.messages().getLast().content();
        String dish = prompt.startsWith("Course: starter") ? "ST1" : prompt.startsWith("Course: dessert") ? "DE1"
                : prompt.contains("no nuts") ? "MA2" : "MA1";
        String vegan = prompt.startsWith("Course: starter") ? "ST1" : prompt.startsWith("Course: main") ? "MA2" : "DE2";
        return ScriptedModel.reply("{\"dish\": \"%s\", \"veganDish\": \"%s\"}".formatted(dish, vegan));
    }

    private void scriptTheModel() {
        if (provider.equals("scripted")) {
            model().reset();
            model().respondWith(TwoHouses::asTheLiveModelDid);
        }
    }

    // ── The hall ─────────────────────────────────────────────────────

    /** 12 March: the kitchen is out of chickpeas, so this order can't be met. */
    public static final String FRIDAY_12 =
            "\"order\": {\"date\": \"2027-03-12\", \"guests\": 40, \"vegans\": 6, \"noNuts\": true}";
    public static final String FRIDAY_19 =
            "\"order\": {\"date\": \"2027-03-19\", \"guests\": 25, \"vegans\": 4, \"noNuts\": false}";

    /** What the customer is told, and what the desk did for it. */
    public record Answer(String kind, String text, List<String> reasons, String taskId, int sends,
                         List<JsonNode> trace) {

        /** The events of one kind in the trace. */
        public List<JsonNode> did(String kind) {
            return trace.stream().filter(event -> event.path("kind").asString().equals(kind))
                    .map(event -> event.path("data")).toList();
        }
    }

    /** A running hall of its own, for a test that puts something between the two houses. */
    public Desk anotherDesk(URI partner) {
        return new Desk(start("desk", 0, "--desk.partners[0].name=Copperpan Kitchen",
                "--desk.partners[0].url=" + partner, "--desk.partners[0].token=dev-wren-street"));
    }

    public Answer lunch(String fields) {
        return desk.lunch(fields);
    }

    public record Desk(ConfigurableApplicationContext app) implements AutoCloseable {

        /** @param fields the fields of the request, without the braces */
        public HttpResponse<String> ask(String fields) {
            return post(url("/lunches"), null, "{" + fields + "}");
        }

        public Answer lunch(String fields) {
            HttpResponse<String> response = ask(fields);
            if (response.statusCode() != 200) {
                throw new AssertionError("the desk answered " + response.statusCode() + ": " + response.body());
            }
            JsonNode answer = JSON.readTree(response.body());
            return new Answer(answer.path("kind").asString(), answer.path("text").asString(),
                    answer.path("reasons").valueStream().map(JsonNode::asString).toList(),
                    answer.path("taskId").isString() ? answer.path("taskId").asString() : null,
                    answer.path("sends").asInt(),
                    get(url("/runs/" + answer.path("runId").asString())).path("trace").valueStream().toList());
        }

        public int port() {
            return Integer.parseInt(app.getEnvironment().getProperty("local.server.port"));
        }

        private URI url(String path) {
            return URI.create("http://127.0.0.1:" + port() + path);
        }

        @Override
        public void close() {
            app.close();
        }
    }

    // ── The kitchen, from inside ─────────────────────────────────────

    public ScriptedModel model() {
        return caterer.getBean(ScriptedModel.class);
    }

    public List<Kitchen.Hold> holds() {
        return caterer.getBean(Kitchen.class).diary();
    }

    /** What the back office shows: every task with its state and its model calls. */
    public List<JsonNode> tasks() {
        return JSON.readTree(send(request(catererUrl("/back-office"), STAFF)).body()).path("tasks").valueStream().toList();
    }

    /** Every task has ended; what the kitchen holds now is what it will hold. */
    public void awaitTheKitchen() {
        await("every task to end", () -> !tasks().isEmpty() && tasks().stream().allMatch(task ->
                List.of("COMPLETED", "FAILED", "REJECTED", "CANCELED").contains(task.path("state").asString())));
    }

    public int modelCalls() {
        return tasks().stream().mapToInt(task -> task.path("modelCalls").asInt()).sum();
    }

    public void withdrawTheHallsTokenAfter(int requests) {
        post(catererUrl("/demo/withdraw?caller=wren-street&after=" + requests), STAFF, "");
    }

    public URI catererUrl(String path) {
        return URI.create("http://127.0.0.1:" + catererPort + path);
    }

    public void stopCaterer() {
        caterer.close();
    }

    /** On the same port: the same address, and an empty memory. */
    public void restartCaterer() {
        stopCaterer();
        caterer = startCaterer(catererPort);
        scriptTheModel();
    }

    public void reset() {
        post(catererUrl("/demo/reset"), STAFF, "");
        scriptTheModel();
    }

    /** One JSON-RPC call, as any client could send it. A stream is read to its end. */
    public HttpResponse<String> call(String token, String method, String params) {
        return post(catererUrl("/a2a"), token, """
                {"jsonrpc": "2.0", "id": "1", "method": "%s", "params": %s}""".formatted(method, params));
    }

    // ── Plain HTTP ───────────────────────────────────────────────────

    public static JsonNode get(URI url) {
        return JSON.readTree(send(HttpRequest.newBuilder(url)).body());
    }

    public static HttpResponse<String> post(URI url, String token, String body) {
        return send(request(url, token).header("Content-Type", "application/json").header("A2A-Version", "1.0")
                .POST(HttpRequest.BodyPublishers.ofString(body)));
    }

    private static HttpRequest.Builder request(URI url, String token) {
        HttpRequest.Builder request = HttpRequest.newBuilder(url);
        return token == null ? request : request.header("Authorization", "Bearer " + token);
    }

    /** The status of a GET with that token, or with none. */
    public static int status(URI url, String token) {
        return send(request(url, token)).statusCode();
    }

    private static HttpResponse<String> send(HttpRequest.Builder request) {
        try {
            return HTTP.send(request.timeout(Duration.ofSeconds(60)).build(), HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** Waits for something that has to happen, however slow the machine is. */
    public static void await(String what, BooleanSupplier happened) {
        long giveUp = System.nanoTime() + Duration.ofSeconds(60).toNanos();
        while (!happened.getAsBoolean()) {
            if (System.nanoTime() > giveUp) {
                throw new AssertionError("waited 60 s for: " + what);
            }
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
    }

    @Override
    public void close() {
        if (desk != null) {
            desk.close();
        }
        caterer.close();
    }
}
