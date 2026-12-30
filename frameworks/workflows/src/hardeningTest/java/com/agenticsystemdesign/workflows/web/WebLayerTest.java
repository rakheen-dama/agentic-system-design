package com.agenticsystemdesign.workflows.web;

import static org.assertj.core.api.Assertions.assertThat;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.exception.ModelNotFoundException;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.test.mock.MockChatModel;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The endpoints as Spring wires them: who may call, what is a bad request, and what demo.sh reads. */
@SpringBootTest
@AutoConfigureMockMvc
class WebLayerTest {

    private static final String SELF = "localhost:80"; // MockMvc's own address
    private static final String CANCEL = "Cancel Thursday.";
    private static Function<ChatRequest, AiMessage> answers;
    private static int calls;

    @TestBean
    private ChatModel client;
    @Autowired
    private MockMvcTester http;
    @Autowired
    private JsonMapper json;

    static ChatModel client() {
        return MockChatModel.thatResponds(request -> {
            calls++;
            return answers.apply(request);
        }).thenRepeats();
    }

    @Test
    void onlyJsonFromThisHostIsTaken() {
        for (String path : new String[] {"/route", "/chain", "/parallel", "/loop"}) {
            assertThat(http.post().uri(path).header("Host", "rebound.example:8137")
                    .contentType(MediaType.APPLICATION_JSON).content("{}")).hasStatus(HttpStatus.FORBIDDEN);
            for (MediaType other : new MediaType[] {MediaType.TEXT_PLAIN, MediaType.APPLICATION_FORM_URLENCODED,
                    MediaType.APPLICATION_YAML}) {
                assertThat(http.post().uri(path).header("Host", SELF).contentType(other).content("{}")).as("" + other)
                        .hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
            }
        }
        assertThat(http.get().uri("/runs/x").header("Host", "rebound.example:8137")).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(http.get().uri("/runs/x").header("Host", SELF)).hasStatus(HttpStatus.NOT_FOUND);
    }

    @Test
    void whatIsMissingOrUnknownStartsNothing() {
        calls = 0;
        for (String bad : new String[] {"{}", "{\"message\": \" \\n\"}", "{\"message\": \"" + "x".repeat(501) + "\"}",
                "{\"message\": \"x\", \"form\": \"other\"}", "{\"message\": \"x\", \"choice\": \"SPA\"}",
                "{\"message\": \"x\", \"choice\": \"ROOM_HIRE\", \"form\": \"tutorial\"}", "null"}) {
            assertThat(post("/route", bad)).as(bad).hasStatus(HttpStatus.BAD_REQUEST);
        }
        assertThat(post("/parallel", "{\"fault\": \"other\"}")).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(post("/parallel", "{\"form\": \"rival\"}")).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(post("/chain", "{}")).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(post("/loop", "{\"notice\": \"x\"}")).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(calls).isZero();
    }

    @Test
    void eachFormOfTheRouteIsItsOwnGraph() throws Exception {
        String[] read = new String[1];
        answers = request -> {
            read[0] = request.messages().toString();
            return AiMessage.from(read[0].contains("List every team")
                    ? "{\"candidates\": [\"CLASS_BOOKINGS\", \"ROOM_HIRE\"]}" : "UNKNOWN");
        };
        JsonNode ours = ok(post("/route", "{\"message\": \"" + CANCEL + "\"}"));
        assertThat(ours.at("/answer/text").asString())
                .startsWith("Is this about your class bookings or your room hire?");
        assertThat(ours.at("/answer/cancelled").toString()).isEqualTo("[]");
        assertThat(ours.at("/answer/stopped").isNull()).isTrue();
        for (String form : new String[] {"tutorial", "rival"}) {
            JsonNode other = ok(post("/route", "{\"message\": \"" + CANCEL + "\", \"form\": \"" + form + "\"}"));
            assertThat(other.at("/answer/text").asString()).contains("a payment?");
            assertThat(read[0]).contains(form.equals("rival") ? "whether it means a class or a room" : "In case it");
        }
        answers = request -> AiMessage.from("Which one?");
        JsonNode picked = ok(post("/route", "{\"message\": \"" + CANCEL + "\", \"choice\": \"room_hire\"}"));
        assertThat(picked.at("/answer/text").asString()).isEqualTo("Which one?");
        JsonNode run = ok(http.get().uri("/runs/" + picked.path("run").asString()).header("Host", SELF).exchange());
        assertThat(run.at("/totals/calls").asInt()).isEqualTo(1);
        assertThat(run.at("/calls/0/agent").asString()).isEqualTo("rooms");
        assertThat(run.toString()).as("never a prompt").doesNotContain(CANCEL);
    }

    @Test
    void aBrokenServerCostsOneSectionInOursAndTheWholeReviewInTheTutorials() throws Exception {
        answers = request -> AiMessage.from("{\"findings\": []}");
        assertThat(ok(post("/parallel", "{}")).at("/answer/summary").asString()).startsWith("Review complete.");
        assertThat(ok(post("/parallel", "{\"fault\": \"fails\"}")).at("/answer/notReviewed").toString())
                .isEqualTo("[\"Termination: SERVER_ERROR (InternalServerException)\"]");
        MvcTestResult thrown = post("/parallel", "{\"fault\": \"fails\", \"form\": \"tutorial\"}");
        assertThat(thrown).hasStatus(HttpStatus.SERVICE_UNAVAILABLE);
        JsonNode problem = json.readTree(thrown.getResponse().getContentAsString());
        assertThat(problem.path("detail").asString()).isEqualTo("SERVER_ERROR (InternalServerException)");
        JsonNode run = ok(http.get().uri("/runs/" + problem.path("run").asString()).header("Host", SELF).exchange());
        assertThat(run.at("/totals/calls").asInt()).as("four sections, and three tries for the fifth").isEqualTo(7);
    }

    /** Null for a section trips over our own code. In the tutorial's form that is a slip of the model, and no 500. */
    @Test
    void aSlipInTheTutorialsFormStillHasItsRun() throws Exception {
        answers = request -> AiMessage.from("null");
        MvcTestResult thrown = post("/parallel", "{\"form\": \"tutorial\"}");
        assertThat(thrown).hasStatus(HttpStatus.SERVICE_UNAVAILABLE);
        JsonNode problem = json.readTree(thrown.getResponse().getContentAsString());
        assertThat(problem.path("detail").asString()).isEqualTo("it threw NullPointerException");
        assertThat(problem.path("run").asString()).startsWith("run-");
    }

    @Test
    void theChainAndTheLoopSayHowTheyEnded() throws Exception {
        answers = request -> {
            throw new ModelNotFoundException("words of the provider");
        };
        for (String[] call : new String[][] {{"/chain", "{\"exhibit\": \"compass\"}"},
                {"/loop", "{\"notice\": \"cards-good-plain\"}"}}) {
            JsonNode reply = ok(post(call[0], call[1]));
            assertThat(reply.at("/answer/why").asString()).isEqualTo("STOPPED: FAILED (ModelNotFoundException)");
        }
        answers = request -> AiMessage.from(request.messages().toString().contains("Give the two fields")
                ? "{\"maker\": \"Edith Varrick\", \"madeYear\": 1866}" : "A text.");
        JsonNode texts = ok(post("/chain", "{\"exhibit\": \"compass\"}")).at("/answer/texts");
        assertThat(texts.at("/facts/maker").asString()).isEqualTo("Edith Varrick");
        assertThat(texts.at("/facts/madeYear").asInt()).isEqualTo(1866);
        assertThat(texts.path("label").asString() + texts.path("audio").asString()).isEqualTo("A text.A text.");
    }

    private MvcTestResult post(String path, String body) {
        return http.post().uri(path).header("Host", SELF).contentType(MediaType.APPLICATION_JSON).content(body)
                .exchange();
    }

    private JsonNode ok(MvcTestResult answer) throws Exception {
        assertThat(answer).hasStatusOk();
        return json.readTree(answer.getResponse().getContentAsString());
    }
}
