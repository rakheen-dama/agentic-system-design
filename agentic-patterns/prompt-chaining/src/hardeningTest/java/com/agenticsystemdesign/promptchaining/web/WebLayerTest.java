package com.agenticsystemdesign.promptchaining.web;

import static com.agenticsystemdesign.promptchaining.chain.Harness.facts;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.promptchaining.gateway.ModelException;
import com.agenticsystemdesign.promptchaining.gateway.ScriptedModel;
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

/** The endpoints as Spring wires them: who may call, what is a bad request, and what demo.sh reads. */
@SpringBootTest(properties = {"agent.model.provider=scripted", "agent.retry.base-delay=1ms",
        "agent.retry.max-delay=1ms"})
@AutoConfigureMockMvc
class WebLayerTest {

    private static final String SELF = "localhost:80"; // MockMvc's own address
    private static final String COMPASS = "{\"exhibit\": \"compass\"}";

    @Autowired
    private MockMvcTester http;
    @Autowired
    private ScriptedModel model;
    @Autowired
    private JsonMapper json;

    @BeforeEach
    void forgetTheScript() {
        model.reset();
        model.respondWith(request -> ScriptedModel.reply("Edith Varrick made it in 1866."));
    }

    @Test
    void onlyJsonFromThisHostIsTaken() {
        for (String path : new String[] {"/chains", "/chains/abc/resume", "/comparisons"}) {
            assertThat(http.post().uri(path).header("Host", "rebound.example:8120")
                    .contentType(MediaType.APPLICATION_JSON).content(COMPASS)).hasStatus(HttpStatus.FORBIDDEN);
            assertThat(http.post().uri(path).header("Host", SELF).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .content("exhibit=compass")).hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        }
        assertThat(get("/exhibits/compass", "rebound.example:8120")).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(model.received()).isEmpty();
    }

    @Test
    void whatIsMissingIs404AndWhatIsWrongIs400() throws Exception {
        assertThat(get("/exhibits/sextant", SELF)).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(get("/chains/abc", SELF)).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(get("/runs/abc", SELF)).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(post("/chains", "{\"exhibit\": \"sextant\"}")).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(post("/chains", "{}")).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(post("/chains/abc/resume", "{}")).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(post("/chains", "{\"exhibit\": \"compass\", \"maxSteps\": 0}")).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(post("/comparisons", COMPASS)).as("no mode").hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(model.received()).isEmpty();

        model.enqueueReply(facts("Edith Varrick", 1866));
        String id = body(post("/chains", COMPASS)).path("id").asString();
        for (String notes : new String[] {"[]", "[\"\"]", "[null]"}) {
            assertThat(post("/chains/" + id + "/resume", "{\"notes\": " + notes + "}")).as(notes)
                    .hasStatus(HttpStatus.BAD_REQUEST);
        }
        assertThat(body(get("/chains/" + id, SELF)).path("status").asString()).as("still as it was").isEqualTo("DONE");
    }

    @Test
    void aLimitStopsAChainAndAnOutageLeavesNoComparison() throws Exception {
        model.enqueueReply(facts("Edith Varrick", 1866));
        JsonNode stopped = body(post("/chains", "{\"exhibit\": \"compass\", \"maxSteps\": 2}"));
        assertThat(stopped.path("status").asString()).isEqualTo("STOPPED");
        assertThat(stopped.path("stoppedAt").asString()).isEqualTo("AUDIO");
        assertThat(stopped.path("problems").path(0).asString()).isEqualTo("the run has used its 2 model calls");
        assertThat(stopped.path("texts").isEmpty()).isTrue();

        JsonNode done = body(post("/chains/" + stopped.path("id").asString() + "/resume", "{}"));
        assertThat(done.path("status").asString()).isEqualTo("DONE");
        assertThat(done.path("texts").path("CHILDREN").asString()).isEqualTo("Edith Varrick made it in 1866.");
        JsonNode run = body(get("/runs/" + done.path("runId").asString(), SELF));
        assertThat(run.path("totals").path("calls").asInt()).isEqualTo(2);

        model.enqueueReply(facts("Edith Varrick", 1866));
        JsonNode corrected = body(post("/chains/" + stopped.path("id").asString() + "/resume",
                "{\"notes\": [\"Edith Varrick made it in 1866.\"]}"));
        assertThat(corrected.path("notes")).isEqualTo(json.readTree("[\"Edith Varrick made it in 1866.\"]"));
        String lastCall = model.received().getLast().messages().getLast().content();
        assertThat(lastCall).contains("- Edith Varrick made it in 1866.").doesNotContain("receipt");

        model.respondWith(request -> {
            throw new ModelException(ModelException.Kind.RETRYABLE, "Ollama returned 500",
                    new IllegalStateException("http://maya:s3cret@ollama"));
        });
        for (String mode : new String[] {"ONE_PROMPT", "UNGATED"}) {
            MvcTestResult answer = post("/comparisons", "{\"exhibit\": \"compass\", \"mode\": \"" + mode + "\"}");
            assertThat(answer).hasStatus(HttpStatus.SERVICE_UNAVAILABLE).bodyText().contains("Ollama returned 500")
                    .doesNotContain("s3cret");
        }
    }

    @Test
    void theOnePromptAnswersWithEverythingAndTheGateComesTooLate() throws Exception {
        model.enqueueReply("""
                {"maker": "Thomas Varrick", "made_year": 1866, "label": "By Thomas Varrick, 1866.", "audio": "A",
                 "children": "C"}""");

        JsonNode answer = body(post("/comparisons", "{\"exhibit\": \"compass\", \"mode\": \"ONE_PROMPT\"}"));

        assertThat(answer.path("facts").path("maker").asString()).isEqualTo("Thomas Varrick");
        assertThat(answer.path("facts").path("madeYear").asInt()).isEqualTo(1866);
        assertThat(answer.path("texts").path("LABEL").asString()).isEqualTo("By Thomas Varrick, 1866.");
        assertThat(answer.path("factsGate").path(0).asString()).contains("worked from 1815 to 1859");
        assertThat(model.received()).hasSize(1);
    }

    private MvcTestResult post(String path, String body) {
        return http.post().uri(path).header("Host", SELF).contentType(MediaType.APPLICATION_JSON).content(body)
                .exchange();
    }

    private MvcTestResult get(String path, String host) {
        return http.get().uri(path).header("Host", host).exchange();
    }

    private JsonNode body(MvcTestResult answer) throws Exception {
        assertThat(answer).hasStatusOk();
        return json.readTree(answer.getResponse().getContentAsString());
    }
}
