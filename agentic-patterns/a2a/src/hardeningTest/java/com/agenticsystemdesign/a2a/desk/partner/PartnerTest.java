package com.agenticsystemdesign.a2a.desk.partner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.agenticsystemdesign.a2a.desk.partner.Reply.Failed;
import com.agenticsystemdesign.a2a.desk.partner.Reply.Finished;
import com.agenticsystemdesign.a2a.desk.partner.Reply.Lost;
import com.agenticsystemdesign.a2a.desk.partner.Reply.NoConnection;
import com.agenticsystemdesign.a2a.desk.partner.Reply.Refused;
import com.agenticsystemdesign.a2a.desk.partner.Reply.Seen;
import com.agenticsystemdesign.a2a.run.Run;
import com.sun.net.httpserver.HttpServer;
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
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.a2aproject.sdk.client.http.JdkA2AHttpClient;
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
    private volatile boolean flood;
    private volatile CompletableFuture<Boolean> hungUp = new CompletableFuture<>();
    private volatile String authorization;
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
                byte[] working = ("data: {\"jsonrpc\": \"2.0\", \"id\": \"" + requestId + "\", \"result\": "
                        + update("t1", "TASK_STATE_WORKING") + "}\n\n").getBytes(StandardCharsets.UTF_8);
                while (flood) { // a WORKING update after another, as fast as the line takes them
                    exchange.getResponseBody().write(working);
                }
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
        flood = false;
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

    @Test
    void aPartnerThatNeverStopsTalkingIsLeftAtTheDeadline() {
        flood = true;
        events(task("t1", "TASK_STATE_WORKING"));
        Reply reply = assertTimeoutPreemptively(Duration.ofSeconds(20),
                () -> partner(Duration.ofSeconds(1), Duration.ofMillis(500)).send(ORDER));
        assertThat(reply).isInstanceOfSatisfying(Lost.class, lost -> assertThat(lost.why()).isEqualTo("no end in time"));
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

    private A2aPartner partner(Duration callLimit, Duration limit, boolean streaming, List<String> extensions) {
        String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/a2a";
        AgentCard card = AgentCard.builder().name("Stub").description("d").version("1")
                .supportedInterfaces(List.of(new AgentInterface("JSONRPC", url)))
                .capabilities(AgentCapabilities.builder().streaming(streaming).extensions(extensions.stream()
                        .map(uri -> AgentExtension.builder().uri(uri).build()).toList()).build())
                .defaultInputModes(List.of("application/json")).defaultOutputModes(List.of("application/json"))
                .skills(List.of(AgentSkill.builder().id("event-menu").name("n").description("d").tags(List.of("t"))
                        .build())).build();
        return new A2aPartner("Stub", card, new JdkA2AHttpClient(), "secret", callLimit, new Run("test", 1, 1), limit, Drop.NEVER);
    }
}
