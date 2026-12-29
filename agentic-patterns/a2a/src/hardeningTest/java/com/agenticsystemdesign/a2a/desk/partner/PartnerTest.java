package com.agenticsystemdesign.a2a.desk.partner;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.a2a.caterer.CatererHouse;
import com.agenticsystemdesign.a2a.desk.DeskHouse;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import com.agenticsystemdesign.a2a.desk.partner.Reply.Failed;
import com.agenticsystemdesign.a2a.desk.partner.Reply.Finished;
import com.agenticsystemdesign.a2a.desk.partner.Reply.Lost;
import com.agenticsystemdesign.a2a.desk.partner.Reply.NoConnection;
import com.agenticsystemdesign.a2a.desk.partner.Reply.Refused;
import com.agenticsystemdesign.a2a.desk.partner.Reply.Seen;
import com.agenticsystemdesign.a2a.run.Run;
import com.agenticsystemdesign.a2a.run.TraceEvent;
import com.sun.net.httpserver.HttpServer;
import org.a2aproject.sdk.client.http.A2AHttpClient;
import org.a2aproject.sdk.client.http.A2AHttpResponse;
import org.a2aproject.sdk.client.http.JdkA2AHttpClient;
import org.a2aproject.sdk.client.http.ServerSentEvent;
import org.a2aproject.sdk.spec.AgentCapabilities;
import org.a2aproject.sdk.spec.AgentCard;
import org.a2aproject.sdk.spec.AgentExtension;
import org.a2aproject.sdk.spec.AgentInterface;
import org.a2aproject.sdk.spec.AgentSkill;
import org.a2aproject.sdk.spec.DataPart;
import org.a2aproject.sdk.spec.Message;
import org.a2aproject.sdk.spec.TaskState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** What each way a partner can answer, or not answer, becomes. The rows of {@link Reply}, against a stub. */
class PartnerTest {

    private static final Message ORDER = Message.builder().role(Message.Role.ROLE_USER)
            .parts(List.of(new DataPart(Map.of("guests", 40)))).build();
    private static final String WORKING = "\"status\": {\"state\": \"TASK_STATE_WORKING\"}";
    private static final Pattern ID = Pattern.compile("\"id\"\\s*:\\s*\"([^\"]+)\"");

    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
    private final CountDownLatch testIsOver = new CountDownLatch(1);
    private volatile int status = 200;
    private volatile String type;
    private volatile String answer;
    private volatile boolean staysOpen;
    private volatile CompletableFuture<Boolean> hungUp = new CompletableFuture<>();
    private volatile String authorization;
    private String token = "secret";
    private volatile String extensions;
    private HttpServer server;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(threads);
        server.createContext("/a2a", exchange -> {
            authorization = exchange.getRequestHeaders().getFirst("Authorization");
            extensions = exchange.getRequestHeaders().getFirst("A2A-Extensions");
            String request = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            Matcher id = ID.matcher(request);
            String requestId = id.find() ? id.group(1) : "";
            if (answer == null) { // accepts the call and stays silent
                waitForTheEnd();
                exchange.close();
                return;
            }
            boolean plain = request.contains("GetTask") || request.contains("CancelTask"); // wants bare JSON
            byte[] body = (plain ? answer.replaceFirst("^data: ", "") : answer)
                    .replace("$ID", requestId).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", type);
            exchange.sendResponseHeaders(status, body.length == 0 ? -1 : 0);
            exchange.getResponseBody().write(body);
            try {
                while (staysOpen) { // a comment line now and then, until nobody is there to read it
                    exchange.getResponseBody().flush();
                    Thread.sleep(20);
                    exchange.getResponseBody().write(":\n\n".getBytes(StandardCharsets.UTF_8));
                }
            } catch (IOException | InterruptedException gone) {
                hungUp.complete(true);
            }
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        testIsOver.countDown();
        staysOpen = false;
        server.stop(0);
        threads.shutdownNow();
    }

    private void waitForTheEnd() {
        try {
            testIsOver.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void onlyARefusalBeforeTheOrderIsReadCountsAsOne() {
        for (int refusal : new int[] {401, 403}) {
            http(refusal, "text/plain", "no");
            assertThat(partner().send(ORDER)).isEqualTo(new Refused("HTTP " + refusal));
            assertThat(partner().subscribe("t")).isEqualTo(new Refused("HTTP " + refusal));
            assertThat(partner().get("t")).isEqualTo(new Refused("HTTP " + refusal));
            assertThat(partner().cancel("t")).isEqualTo(new Refused("HTTP " + refusal));
        }
        for (int code : new int[] {-32700, -32600, -32602, -32603}) { // parse, request, parameters, internal
            error(code);
            assertThat(partner().send(ORDER)).as("send, error " + code).isInstanceOf(Lost.class);
            assertThat(partner().get("t")).as("get, error " + code).isInstanceOf(Lost.class);
        }
        for (int code : new int[] {-32601, -32001, -32004, -32005}) { // no method, no task, unsupported, content type
            error(code);
            assertThat(partner().send(ORDER)).as("send, error " + code).isInstanceOf(Failed.class);
        }
        error(-32001);
        assertThat(partner().subscribe("t")).isInstanceOf(Failed.class);
        assertThat(partner().get("t")).isInstanceOf(Failed.class);
        error(-32004);
        assertThat(partner().subscribe("t")).as("unsupported, about a task: it is over").isEqualTo(new Finished());
        error(-32002);
        assertThat(partner().cancel("t")).isEqualTo(new Finished());
    }

    @Test
    void anAnswerThatCannotBeReadIsALostOne() {
        for (int code : new int[] {500, 503, 404, 302}) {
            http(code, "text/html", "<h1>Oops</h1>");
            assertThat(partner().send(ORDER)).as("HTML, " + code).isInstanceOf(Lost.class);
            http(code, "text/plain", "");
            assertThat(partner().send(ORDER)).as("empty, " + code).isInstanceOf(Lost.class);
            assertThat(partner().get("t")).as("empty, " + code).isInstanceOf(Lost.class);
        }
        http(200, "application/json", "hello");
        assertThat(partner().send(ORDER)).isInstanceOf(Lost.class);
        assertThat(partner().get("t")).isInstanceOf(Lost.class);
        http(200, "text/event-stream", "data: rubbish\n\n");
        assertThat(partner().send(ORDER)).isInstanceOf(Lost.class);
        for (String result : List.of("{}", "{\"task\": {\"id\": \"t1\", \"contextId\": \"c\"}}",
                "{\"task\": {\"contextId\": \"c\", " + WORKING + "}}",
                "{\"task\": {\"id\": \"t1\", \"contextId\": \"c\", " + WORKING
                        + ", \"artifacts\": [{\"artifactId\": \"a\", \"parts\": [{}]}]}}",
                "{\"statusUpdate\": {\"contextId\": \"c\", " + WORKING + "}}")) {
            events(result);
            Reply reply = partner().send(ORDER);
            assertThat(reply).as(result).isInstanceOf(Lost.class);
            assertThat(((Lost) reply).last()).as(result).isNull();
        }
    }

    @Test
    void aTaskIsFollowedToItsEndAndThenWeHangUp() throws Exception {
        events(task("t1", "TASK_STATE_WORKING"));
        assertThat(partner().send(ORDER)).as("the stream ended early").isInstanceOfSatisfying(Seen.class,
                seen -> assertThat(seen.task().id()).isEqualTo("t1"));
        assertThat(authorization).isEqualTo("Bearer secret");
        assertThat(partner().recognisesRepeats()).as("a card without the extension").isFalse();
        assertThat(partner(List.of("https://example.org/another/v1")).recognisesRepeats()).isFalse();
        assertThat(partner(List.of("https://example.org/another/v1", A2aPartner.MESSAGE_ID_ONCE)).recognisesRepeats())
                .isTrue();
        assertThat(extensions).isEqualTo(A2aPartner.MESSAGE_ID_ONCE);

        for (String last : List.of("TASK_STATE_COMPLETED", "TASK_STATE_INPUT_REQUIRED", "TASK_STATE_AUTH_REQUIRED")) {
            staysOpen = true;
            hungUp = new CompletableFuture<>();
            events(task("t1", "TASK_STATE_WORKING"), update("t1", last));
            assertThat(partner().send(ORDER)).as(last).isInstanceOfSatisfying(Seen.class,
                    seen -> assertThat(seen.task().status().state()).isEqualTo(TaskState.valueOf(last)));
            assertThat(hungUp.get(30, TimeUnit.SECONDS)).as("the connection is closed after " + last).isTrue();
        }
        staysOpen = false;

        String message = "{\"message\": {\"messageId\": \"m\", \"role\": \"ROLE_AGENT\", \"parts\": "
                + "[{\"text\": \"Please\\u001b[31m ring\\nus" + " now".repeat(40) + "\"}]}}";
        events(message);
        assertThat(partner().send(ORDER)).isInstanceOfSatisfying(Failed.class, failed -> assertThat(failed.why())
                .startsWith("it sent a message instead of a task: Please [31m ring us now").hasSizeLessThan(120));
        events(task("t1", "TASK_STATE_WORKING"), message);
        assertThat(partner().send(ORDER)).as("we know the task by now").isInstanceOfSatisfying(Lost.class,
                lost -> assertThat(lost.last().id()).isEqualTo("t1"));
        events(task("t1", "TASK_STATE_WORKING"));
        answer += "data: {\"jsonrpc\": \"2.0\", \"id\": \"$ID\", \"error\": {\"code\": -32001, \"message\": \"no\"}}\n\n";
        assertThat(partner().send(ORDER)).as("an error doesn't unsay the task").isInstanceOfSatisfying(Lost.class,
                lost -> assertThat(lost.last().id()).isEqualTo("t1"));
    }

    @Test
    void aSilentPartnerCostsItsLimitAndNoMore() {
        answer = null;
        long start = System.nanoTime();
        A2aPartner partner = partner(Duration.ofMillis(300), Duration.ofMillis(600));
        assertThat(partner.get("t")).isInstanceOf(Lost.class);
        assertThat(partner.cancel("t")).isInstanceOf(Lost.class);
        assertThat(partner.send(ORDER)).isInstanceOf(Lost.class);
        assertThat(partner.timeLeft().isPositive()).isFalse();
        assertThat(partner.send(ORDER)).as("no time left").isInstanceOf(Lost.class);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(20));
    }

    @Test
    void anErrorTheSdkThrowsIsAReplyToo() {
        Reply reply = partner(Duration.ofSeconds(30), Duration.ofSeconds(60), false).subscribe("t");
        assertThat(reply).isInstanceOfSatisfying(Lost.class,
                lost -> assertThat(lost.why()).contains("does not support resubscription"));
    }

    /**
     * The order's time runs out while events are waiting in the queue. The test holds the run, whose trace the partner
     * writes each event into, so the partner stops at its first event; meanwhile the rest arrive and the deadline
     * passes. Without a look at the time on every event, it would read on and report the task COMPLETED.
     */
    @Test
    void anEventThatWaitedPastTheDeadlineIsNotRead() throws Exception {
        events(task("t1", "TASK_STATE_WORKING"), update("t1", "TASK_STATE_WORKING"),
                update("t1", "TASK_STATE_COMPLETED"));
        Run run = new Run("test", 1, 1);
        CountDownLatch queued = new CountDownLatch(3);
        A2aPartner partner = partner(new CountingLine(queued), run, Duration.ofMillis(300));
        CompletableFuture<Reply> reply;
        synchronized (run) {
            reply = CompletableFuture.supplyAsync(() -> partner.send(ORDER), threads);
            assertThat(queued.await(30, TimeUnit.SECONDS)).as("all three events are in the partner's queue").isTrue();
            while (partner.timeLeft().isPositive()) {
                Thread.sleep(10);
            }
        }
        assertThat(reply.get(30, TimeUnit.SECONDS)).isInstanceOfSatisfying(Lost.class, lost -> {
            assertThat(lost.why()).isEqualTo("no end in time");
            assertThat(lost.last().id()).isEqualTo("t1");
        });
    }

    /** The real HTTP client, counting the events it has handed on to the SDK's client. */
    private static final class CountingLine implements A2AHttpClient {
        private final A2AHttpClient line = new JdkA2AHttpClient();
        private final CountDownLatch handedOn;

        private CountingLine(CountDownLatch handedOn) {
            this.handedOn = handedOn;
        }

        @Override
        public GetBuilder createGet() {
            return line.createGet();
        }

        @Override
        public DeleteBuilder createDelete() {
            return line.createDelete();
        }

        @Override
        public PostBuilder createPost() {
            PostBuilder post = line.createPost();
            return new PostBuilder() {
                @Override
                public CompletableFuture<Void> postAsyncSSE(Consumer<ServerSentEvent> events,
                                                            Consumer<Throwable> error, Runnable end)
                        throws IOException, InterruptedException {
                    return post.postAsyncSSE(event -> {
                        events.accept(event); // by now it is in the partner's queue
                        handedOn.countDown();
                    }, error, end);
                }

                @Override
                public A2AHttpResponse post() throws IOException, InterruptedException {
                    return post.post();
                }

                @Override
                public PostBuilder url(String url) {
                    post.url(url);
                    return this;
                }

                @Override
                public PostBuilder addHeader(String name, String value) {
                    post.addHeader(name, value);
                    return this;
                }

                @Override
                public PostBuilder addHeaders(Map<String, String> headers) {
                    post.addHeaders(headers);
                    return this;
                }

                @Override
                public PostBuilder body(String body) {
                    post.body(body);
                    return this;
                }

                @Override
                public PostBuilder followRedirects(boolean follow) {
                    post.followRedirects(follow);
                    return this;
                }
            };
        }
    }

    /** The HTTP client's error quotes the header it refuses, and a reply's words are shown and kept in the trace. */
    @Test
    void ourTokenIsNeverQuoted() {
        token = "FAKE-token-for-a-test\r";
        for (Reply reply : List.of(partner().send(ORDER), partner().get("t"), partner().cancel("t"))) {
            assertThat(reply).isInstanceOf(Lost.class);
            assertNoPieceOfTheToken(reply);
            assertThat(((Lost) reply).why()).contains("a character that a header can't");
        }

        token = "FAKE-token-for-a-test";
        http(200, "text/event-stream", "data: {\"jsonrpc\": \"2.0\", \"id\": \"$ID\", \"error\": {\"code\": -32603, "
                + "\"message\": \"bad token " + token + "\"}}\n\n");
        for (Reply reply : List.of(partner().send(ORDER), partner().subscribe("t"), partner().get("t"),
                partner().cancel("t"))) {
            assertThat(((Lost) reply).why()).as("a partner that repeats it").contains("bad token [token]");
        }

        assertThat(new DeskHouse.PartnerSettings("Stub", "url", token).toString()).doesNotContain("FAKE");
        assertThat(new CatererHouse.Settings("url", null, null, Map.of("hall", token), token).toString())
                .doesNotContain("FAKE");
    }

    /** In a message, a question, an offer or an error, whole or cut off at the 80th character: never. */
    @Test
    void aPartnerThatRepeatsOurTokenDoesNotGetItIntoAReplyOrTheTrace() {
        token = "FAKE-token/\"for\"=a-test"; // JSON writes some of these characters in another way
        String repeated = token.replace("\"", "\\\"");
        for (String text : List.of("bad token " + repeated, "x".repeat(30) + repeated, "x".repeat(70) + repeated)) {
            events("{\"message\": {\"messageId\": \"m\", \"role\": \"ROLE_AGENT\", \"parts\": [{\"text\": \"" + text + "\"}]}}");
            Reply reply = partner().send(ORDER);
            assertThat(reply).isInstanceOf(Failed.class);
            assertNoPieceOfTheToken(reply);
        }

        String asks = "{\"task\": {\"id\": \"t1\", \"contextId\": \"c\", \"status\": {\"state\": "
                + "\"TASK_STATE_INPUT_REQUIRED\", \"message\": {\"messageId\": \"m\", \"role\": \"ROLE_AGENT\", \"parts\": "
                + "[{\"text\": \"bad token " + repeated + "\"}]}}}}";
        events(asks);
        Run run = new Run("test", 1, 1);
        Outcome asked = new TaskFollower(partner(new JdkA2AHttpClient(), run, Duration.ofSeconds(60)), ORDER, run).follow();
        assertThat(asked).isEqualTo(new Outcome.Unknown("t1", "it asked: bad token [token]"));
        assertThat(run.trace()).extracting(TraceEvent::kind).contains("SEND", "EVENT", "CANCEL");
        assertNoPieceOfTheToken(run.trace());

        events(task("t1", "TASK_STATE_COMPLETED").replace("\"contextId\"", "\"artifacts\": [{\"artifactId\": \"a\", \"parts\": "
                + "[{\"data\": {\"guests\": 40, \"" + repeated + "\": [\"" + repeated + "\"]}}]}], \"contextId\""));
        assertThat(partner().send(ORDER)).isInstanceOfSatisfying(Seen.class, seen -> {
            assertThat(((DataPart) seen.task().artifacts().getFirst().parts().getFirst()).data())
                    .isEqualTo(Map.of("guests", 40.0, "[token]", List.of("[token]")));
            assertNoPieceOfTheToken(seen);
        });
        events(asks.replace("INPUT_REQUIRED", "WORKING"));
        answer += "data: {\"jsonrpc\": \"2.0\", \"id\": \"$ID\", \"error\": {\"code\": -32001, \"message\": \"" + repeated
                + "\"}}\n\n";
        assertThat(partner().send(ORDER)).isInstanceOfSatisfying(Lost.class, lost -> {
            assertThat(lost.last().id()).isEqualTo("t1");
            assertNoPieceOfTheToken(lost);
        });
    }

    /** Masked, it would name no task of theirs; as it came, it would be shown. It proves nothing either way. */
    @Test
    void aTaskWithOurTokenInItsIdIsNeitherShownNorAskedAbout() {
        token = "FAKE-token-for-a-test";
        for (String state : List.of("TASK_STATE_WORKING", "TASK_STATE_INPUT_REQUIRED", "TASK_STATE_COMPLETED")) {
            events(task("t-" + token, state));
            Run run = new Run("test", 1, 1);
            A2aPartner partner = partner(Duration.ofSeconds(30), Duration.ofSeconds(60), true,
                    List.of(A2aPartner.MESSAGE_ID_ONCE), new JdkA2AHttpClient(), run);
            assertThat(new TaskFollower(partner, ORDER, run).follow()).as(state)
                    .isEqualTo(new Outcome.Unknown(null, "its task's id has our token in it"));
            assertThat(run.trace()).extracting(TraceEvent::kind).containsExactly("SEND", "EVENT", "FAILED");
            assertNoPieceOfTheToken(run.trace());
        }
        events(task("t-" + token, "TASK_STATE_WORKING"));
        answer += "data: {\"jsonrpc\": \"2.0\", \"id\": \"$ID\", \"error\": {\"code\": -32603, \"message\": \"no\"}}\n\n";
        assertThat(partner().send(ORDER)).as("lost, with that task as last seen").isInstanceOf(Failed.class);
    }

    /** Only what the partner wrote is masked: the names of the protocol's own fields stay. */
    @Test
    void aTokenThatIsAlsoAWordOfTheProtocolLeavesTheTaskReadable() {
        for (String word : List.of("status", "data", "id\": \"t1")) {
            token = word;
            events(task("t1", "TASK_STATE_COMPLETED").replace("\"contextId\"", "\"artifacts\": [{\"artifactId\": \"a\", "
                    + "\"parts\": [{\"data\": {\"dish\": \"status, data\", \"none\": null}}]}], \"contextId\""));
            assertThat(partner().send(ORDER)).as(word).isInstanceOfSatisfying(Seen.class, seen -> {
                assertThat(seen.task().id()).isEqualTo("t1");
                assertThat(seen.task().status().state()).isEqualTo(TaskState.TASK_STATE_COMPLETED);
                Map<?, ?> data = (Map<?, ?>) ((DataPart) seen.task().artifacts().getFirst().parts().getFirst()).data();
                assertThat(data.get("dish")).isEqualTo("status, data".replace(word, "[token]"));
                assertThat(data.containsKey("none")).as("a field without a value is still there").isTrue();
            });
        }
    }

    private void assertNoPieceOfTheToken(Object shown) {
        for (int i = 0; i + 8 <= token.length(); i++) {
            assertThat(shown.toString()).doesNotContain(token.substring(i, i + 8));
        }
    }

    @Test
    void whenNobodyListensNothingWasSent() {
        server.stop(0);
        assertThat(partner().send(ORDER)).isEqualTo(new NoConnection());
        assertThat(partner().subscribe("t")).isEqualTo(new NoConnection());
        assertThat(partner().get("t")).isEqualTo(new NoConnection());
    }

    @Test
    void aPartnersWordsAreMadeFitToShow() {
        assertThat(PartnerText.shown(null)).isEmpty();
        assertThat(PartnerText.shown("  Caf\u00e9 \u00a39 ")).isEqualTo("Caf\u00e9 \u00a39");
        assertThat(PartnerText.shown("a\u0000b\r\nc\u202ed\u2028e\u200bf\u001b]0;x\u0007")).isEqualTo("a b c d e f ]0;x");
        assertThat(PartnerText.shown("\ud83c\udf72".repeat(100))).isEqualTo("\ud83c\udf72".repeat(80));
    }

    // ── The stub's answers ───────────────────────────────────────────

    private void http(int status, String type, String answer) {
        this.status = status;
        this.type = type;
        this.answer = answer;
    }

    private void error(int code) {
        http(200, "text/event-stream", "data: {\"jsonrpc\": \"2.0\", \"id\": \"$ID\", \"error\": {\"code\": " + code
                + ", \"message\": \"no\"}}\n\n");
    }

    private void events(String... results) {
        StringBuilder stream = new StringBuilder();
        for (String result : results) {
            stream.append("data: {\"jsonrpc\": \"2.0\", \"id\": \"$ID\", \"result\": ").append(result).append("}\n\n");
        }
        http(200, "text/event-stream", stream.toString());
    }

    private static String task(String id, String state) {
        return "{\"task\": {\"id\": \"" + id + "\", \"contextId\": \"c\", \"status\": {\"state\": \"" + state + "\"}}}";
    }

    private static String update(String id, String state) {
        return task(id, state).replace("\"task\": {\"id\"", "\"statusUpdate\": {\"taskId\"");
    }

    private A2aPartner partner() {
        return partner(Duration.ofSeconds(30), Duration.ofSeconds(60));
    }

    private A2aPartner partner(Duration callLimit, Duration limit) {
        return partner(callLimit, limit, true);
    }

    private A2aPartner partner(List<String> extensions) {
        return partner(Duration.ofSeconds(30), Duration.ofSeconds(60), true, extensions);
    }

    private A2aPartner partner(Duration callLimit, Duration limit, boolean streaming) {
        return partner(callLimit, limit, streaming, List.of());
    }

    private A2aPartner partner(A2AHttpClient http, Run run, Duration limit) {
        return partner(Duration.ofSeconds(30), limit, true, List.of(), http, run);
    }

    private A2aPartner partner(Duration callLimit, Duration limit, boolean streaming, List<String> extensions) {
        return partner(callLimit, limit, streaming, extensions, new JdkA2AHttpClient(), new Run("test", 1, 1));
    }

    private A2aPartner partner(Duration callLimit, Duration limit, boolean streaming, List<String> extensions,
                               A2AHttpClient http, Run run) {
        String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/a2a";
        AgentCard card = AgentCard.builder().name("Stub").description("d").version("1")
                .supportedInterfaces(List.of(new AgentInterface("JSONRPC", url)))
                .capabilities(AgentCapabilities.builder().streaming(streaming).extensions(extensions.stream()
                        .map(uri -> AgentExtension.builder().uri(uri).build()).toList()).build())
                .defaultInputModes(List.of("application/json")).defaultOutputModes(List.of("application/json"))
                .skills(List.of(AgentSkill.builder().id("event-menu").name("n").description("d").tags(List.of("t"))
                        .build())).build();
        return new A2aPartner("Stub", card, http, token, callLimit, run, limit, Drop.NEVER);
    }
}
