package com.agenticsystemdesign.multiagentcoordination.web;

import static com.agenticsystemdesign.multiagentcoordination.Evening.games;
import static com.agenticsystemdesign.multiagentcoordination.Evening.music;
import static com.agenticsystemdesign.multiagentcoordination.Evening.needs;
import static com.agenticsystemdesign.multiagentcoordination.Evening.supper;
import static com.agenticsystemdesign.multiagentcoordination.Evening.text;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.multiagentcoordination.Evening;
import com.agenticsystemdesign.multiagentcoordination.gateway.ModelAdapter;
import com.agenticsystemdesign.multiagentcoordination.gateway.ModelException;
import com.agenticsystemdesign.multiagentcoordination.gateway.ScriptedModel;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** The endpoints as Spring wires them: who may call, what is a bad request, and what demo.sh reads. */
@SpringBootTest(properties = {"agent.model.provider=scripted", "agent.retry.base-delay=1ms", "agent.retry.max-delay=1ms"})
@AutoConfigureMockMvc
class WebLayerTest {

    private static final String SELF = "localhost:80"; // MockMvc's own address

    @Autowired
    private MockMvcTester http;
    @Autowired
    private ModelAdapter model;
    @Autowired
    private JsonMapper json;
    private final CountDownLatch mayAnswer = new CountDownLatch(1);

    @BeforeEach
    void theThreeAnswerAtOnce() {
        script().reset();
        script().respondWith(request -> ScriptedModel.reply(switch (request.purpose()) {
            case "music" -> music("M1", text(request).contains("MILL_FLOOR at 17:00") ? "MILL_FLOOR 17:00" : "MILL_FLOOR 19:00");
            case "supper" -> supper("S10", text(request).contains("MILL_FLOOR at 17:00") ? "MILL_FLOOR 17:00" : "MILL_FLOOR 19:00");
            case "games" -> games("G2", "YARD 17:00");
            default -> needs();
        }));
    }

    /** No plan of one test goes on thinking in the next. */
    @AfterEach
    void letEverybodyAnswer() {
        mayAnswer.countDown();
    }

    private ScriptedModel script() {
        return (ScriptedModel) model;
    }

    @Test
    void onlyJsonFromThisHostIsTaken() {
        for (String path : new String[] {"/plans", "/plans/x/letters"}) {
            assertThat(http.post().uri(path).header("Host", "rebound.example:8125").contentType(MediaType.APPLICATION_JSON)
                    .content(letter("TEAM").toString())).hasStatus(HttpStatus.FORBIDDEN);
            assertThat(http.post().uri(path).header("Host", SELF).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .content("letter=x")).hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
            for (MediaType other : List.of(MediaType.TEXT_PLAIN, MediaType.APPLICATION_YAML)) { // Spring would read YAML, too
                assertThat(http.post().uri(path).header("Host", SELF).contentType(other).content(letter("TEAM").toString()))
                        .hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
            }
        }
        assertThat(http.get().uri("/plans/x").header("Host", "rebound.example:8125")).hasStatus(HttpStatus.FORBIDDEN);
        for (String unknown : new String[] {"/plans/x", "/runs/x"}) {
            assertThat(http.get().uri(unknown).header("Host", SELF)).hasStatus(HttpStatus.NOT_FOUND);
        }
        assertThat(post("/plans/x/letters", json.createObjectNode().put("text", "hello"))).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(script().received()).isEmpty();
    }

    @Test
    void aPartyThatCannotBeIsABadRequestAndNothingIsStarted() throws Exception {
        ObjectNode[] bad = {json.createObjectNode(), letter("OTHER"), letter("TEAM").put("letter", ""),
                letter("TEAM").put("letter", "x".repeat(1_501)), letter("TEAM").put("guests", 0),
                letter("TEAM").put("opens", 9), letter("TEAM").put("ends", 24), letter("TEAM").put("ends", 17),
                letter("TEAM").put("opens", 12).put("ends", 23), letter("TEAM").put("budget", -1),
                letter("TEAM").put("guests", "many"), letter("TEAM").put("guests", "60"),
                letter("TEAM").put("guests", 60.9), letter("TEAM").put("version", 1), letter("TEAM").put("children", 3),
                letter("TEAM").putNull("budget"), letter("TEAM").putNull("version")};
        for (ObjectNode one : bad) {
            assertThat(post("/plans", one)).as(one.toString()).hasStatus(HttpStatus.BAD_REQUEST);
        }
        assertThat(script().received()).isEmpty();
        ended(started(letter("TEAM").put("letter", "x".repeat(1_500)))); // and it is over before the next test begins
    }

    @Test
    void aLetterIsPlannedAndItsReportAndItsRunCanBeRead() throws Exception {
        for (String version : new String[] {"SHARED_MAP", "TEAM", "IN_TURN", "ONE_READER", "STALE_READER"}) {
            JsonNode started = started(letter(version).put("letter", "<b>Ruby</b> wedding"));
            String report = ended(started);
            assertThat(report).as(version).startsWith("Letter 1: 60 guests, 17:00 to 22:00, £2500. ").contains("MILL_FLOOR");
            assertThat(post("/plans/" + started.path("plan").asString() + "/letters", json.createObjectNode().put("text", "late")))
                    .as(version).hasStatus(HttpStatus.CONFLICT);
            assertThat(json.readTree(body(get("/runs/" + started.path("run").asString()))).at("/totals/calls").asInt())
                    .isPositive();
        }
        assertThat(text(script().received().getLast())).as("text stays text").contains("<b>Ruby</b> wedding");
    }

    /** As demo.sh does it: a call is in flight, she writes, and the plan is made again. */
    @Test
    void sheWritesAgainWhileItReads() throws Exception {
        script().enqueue(request -> {
            await();
            return ScriptedModel.reply(needs());
        });
        JsonNode started = started(letter("ONE_READER"));
        String plan = "/plans/" + started.path("plan").asString();
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (json.readTree(body(get("/runs/" + started.path("run").asString()))).at("/totals/inFlightUsd").asDouble() == 0) {
            assertThat(System.nanoTime()).isLessThan(until);
        }
        assertThat(body(get(plan))).contains("\nstill planning\n");

        for (ObjectNode bad : new ObjectNode[] {json.createObjectNode(), json.createObjectNode().put("text", " "),
                json.createObjectNode().put("text", "x".repeat(1_501)), json.createObjectNode().put("text", "x").put("guests", 0),
                json.createObjectNode().put("text", "x").put("opens", 22),
                // what would be lost without a word: a name that isn't ours, half an hour, no number
                json.createObjectNode().put("text", "we are 90").put("guest", 90), json.createObjectNode().put("text", "x")
                .put("opens", 17.5), json.createObjectNode().put("text", "x").put("guests", "")}) {
            assertThat(post(plan + "/letters", bad)).as(bad.toString()).hasStatus(HttpStatus.BAD_REQUEST);
        }
        String[][] changes = {{"guests", "64"}, {"opens", "16"}, {"ends", "23"}, {"budget", "2600"}}; // each alone
        for (String[] change : changes) {
            assertThat(post(plan + "/letters", json.createObjectNode().put("text", "one more")
                    .put(change[0], Integer.parseInt(change[1])))).hasStatus(HttpStatus.NO_CONTENT);
        }
        assertThat(post(plan + "/letters", json.createObjectNode().put("text", "the sixth"))).hasStatus(HttpStatus.CONFLICT)
                .bodyText().contains("a plan takes 5");

        mayAnswer.countDown();
        assertThat(ended(started)).startsWith("Letter 5: 64 guests, 16:00 to 23:00, £2600. 2 calls, ")
                .contains("  refused: ", "she has written again since her letter was read");
        assertThat(post(plan + "/letters", json.createObjectNode().put("text", "too late"))).hasStatus(HttpStatus.CONFLICT)
                .bodyText().contains("the plan is closed");
    }

    @Test
    void aFifthPlanAtOnceIsToldToWait() throws Exception {
        script().respondWith(request -> {
            await();
            return ScriptedModel.reply(needs());
        });
        JsonNode[] four = new JsonNode[4];
        for (int i = 0; i < 4; i++) {
            four[i] = started(letter("ONE_READER"));
        }
        assertThat(post("/plans", letter("ONE_READER"))).hasStatus(HttpStatus.TOO_MANY_REQUESTS);
        mayAnswer.countDown();
        for (JsonNode one : four) {
            ended(one);
        }
    }

    @Test
    void anOutageEndsInAPlanThatSaysSo() throws Exception {
        script().respondWith(request -> {
            throw new ModelException(ModelException.Kind.RETRYABLE, "Ollama returned 500", null);
        });
        assertThat(ended(started(letter("TEAM")))).contains("  music   OPEN: no answer from the model.",
                "  supper  OPEN: no answer from the model.", "  games   OPEN: no answer from the model.");
        assertThat(script().received()).as("three tries each, and no more").hasSize(9);
    }

    private void await() {
        try {
            assertThat(mayAnswer.await(20, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private ObjectNode letter(String version) {
        return json.createObjectNode().put("letter", Evening.LETTER).put("guests", 60).put("opens", 17).put("ends", 22)
                .put("budget", 2500).put("version", version);
    }

    private JsonNode started(ObjectNode letter) throws Exception {
        MvcTestResult answer = post("/plans", letter);
        assertThat(answer).hasStatus(HttpStatus.ACCEPTED);
        return json.readTree(answer.getResponse().getContentAsString());
    }

    private String ended(JsonNode started) throws Exception {
        for (int i = 0; i < 2_000; i++) {
            String report = body(get("/plans/" + started.path("plan").asString()));
            if (!report.contains("\nstill planning\n")) {
                return report;
            }
            Thread.sleep(10);
        }
        throw new AssertionError("the plan doesn't end");
    }

    private MvcTestResult post(String path, ObjectNode body) {
        return http.post().uri(path).header("Host", SELF).contentType(MediaType.APPLICATION_JSON).content(body.toString())
                .exchange();
    }

    private MvcTestResult get(String path) {
        return http.get().uri(path).header("Host", SELF).exchange();
    }

    private static String body(MvcTestResult answer) throws Exception {
        assertThat(answer).hasStatusOk();
        return answer.getResponse().getContentAsString();
    }
}
