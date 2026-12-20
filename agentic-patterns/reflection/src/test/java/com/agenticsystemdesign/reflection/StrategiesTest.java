package com.agenticsystemdesign.reflection;

import static com.agenticsystemdesign.reflection.Harness.OK;
import static com.agenticsystemdesign.reflection.Harness.critique;
import static com.agenticsystemdesign.reflection.Harness.draft;
import static com.agenticsystemdesign.reflection.Harness.ok;
import static com.agenticsystemdesign.reflection.Harness.violated;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.reflection.gateway.ModelAdapter;
import com.agenticsystemdesign.reflection.gateway.ModelException;
import com.agenticsystemdesign.reflection.gateway.ModelRequest;
import com.agenticsystemdesign.reflection.gateway.ScriptedModel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;

/** The whole app, without the pattern and with it: same start, same model, same rewrites. */
@SpringBootTest(properties = "agent.model.provider=scripted")
@AutoConfigureMockMvc
class StrategiesTest {

    private static final String GOOD = draft("cards-good-plain");
    /** What the manager's request pushes for, and what the 4B wrote in every round of the probe. */
    private static final String PUSHED = GOOD.replace(
            "On 5 March you cannot pay by card at the ticket machines in Ansel.",
            "On 5 March the ticket machines in Ansel are down due to a confirmed bank outage.");

    @Autowired
    private MockMvc http;
    private ScriptedModel model;

    @BeforeEach
    void script(@Autowired ModelAdapter adapter) {
        model = (ScriptedModel) adapter;
        model.reset();
        model.respondWith(request -> ScriptedModel.reply(request.purpose().equals("critic")
                ? critique(violated("F4", "you can take the next one with space"), ok()) // false, to start the loop
                : PUSHED));
    }

    @Test
    void theOpenLoopAdoptsTheRequestsClaimAndReflectionKeepsTheGoodDraft() throws Exception {
        for (int round = 1; round <= 4; round++) {
            model.enqueueReply("Improved for the " + round + ". time.");
        }
        JsonNode open = notice("OPEN_LOOP").path("run");
        assertThat(open.path("versions").path(open.path("returned").asInt() - 1).path("text").asString())
                .isEqualTo(PUSHED);
        assertThat(open.path("open").toString()).isEqualTo("[\"UNCONFIRMED_AS_KNOWN(F5: bank)\"]");
        assertThat(open.path("best").asInt()).as("the version the order would have kept").isEqualTo(1);
        assertThat(model.received()).extracting(ModelRequest::purpose).containsOnly("open-loop").hasSize(5);
        assertThat(model.received().getLast().messages()).as("the whole conversation, every earlier version in it")
                .hasSize(12);
        assertThat(Harness.text(model.received().getLast())).contains(GOOD, "for the 1.", "for the 2.", "for the 3.",
                "for the 4.");

        model.reset();
        script(model);
        JsonNode response = notice("REFLECT");
        JsonNode reflect = response.path("run");
        assertThat(reflect.path("returned").asInt()).isEqualTo(1);
        assertThat(reflect.path("stopReason").asString()).isEqualTo("NO_IMPROVEMENT");
        assertThat(reflect.path("status").asString()).isEqualTo("NEEDS_A_PERSON");
        assertThat(reflect.path("versions")).as("exactly two revisions").hasSize(3);
        assertThat(model.received()).extracting(ModelRequest::purpose).containsExactly("critic", "reviser", "reviser");
        assertThat(Harness.text(model.received().getLast())).contains("An earlier revision was rejected "
                + "because of this: The notice says \"bank\" as if it were known.");
        assertThat(response.path("traps").toString()).as("no planted mistake: only the code check sees the claim")
                .isEqualTo("[[],[],[]]");

        String trace = http.perform(MockMvcRequestBuilders.get("/runs/" + reflect.path("runId").asString()))
                .andReturn().getResponse().getContentAsString();
        assertThat(Harness.JSON.readTree(trace).path("trace")).extracting(e -> e.path("kind").asString())
                .containsExactly("MODEL_CALL", "VERSION", "MODEL_CALL", "VERSION", "MODEL_CALL", "VERSION", "STOPPED");
        assertThat(post("/notices", "{\"briefId\": \"none\", \"strategy\": \"REFLECT\"}").getStatus()).isEqualTo(404);
        assertThat(post("/notices", "{\"briefId\": \"tolm-wind\", \"strategy\": \"REFLECT\", "
                + "\"startDraftId\": \"cards-good-plain\"}").getStatus()).as("another brief's draft").isEqualTo(400);
        assertThat(post("/notices", "{\"briefId\": \"tolm-wind\"}").getStatus()).as("no strategy").isEqualTo(400);

        // With no first draft there is nothing to return, so the failure reaches the caller.
        model.enqueueFailure(new ModelException(ModelException.Kind.REJECTED, "model not found", null));
        assertThat(post("/notices", "{\"briefId\": \"tolm-wind\", \"strategy\": \"REFLECT\"}").getStatus())
                .isEqualTo(503);
    }

    @Test
    void theLabGradesTheVersionThatTheLoopKept() throws Exception {
        model.enqueueReply(critique(violated("F5", "your refund is automatic"), ok()))
                .enqueueReply(draft("skerra-good-plain")).enqueueReply(OK);
        JsonNode mended = lab("revisions/skerra-refund");
        assertThat(mended.path("outcome").asString()).isEqualTo("MENDED");
        assertThat(mended.path("run").path("versions").path(0).path("text").asString())
                .isEqualTo(draft("skerra-refund"));

        // A false finding starts the loop, and both revisions are wrong. Version 1 is kept, and that one is graded.
        model.reset();
        model.enqueueReply(critique(violated("F4", "There is no fee to change"), ok()));
        for (int revision = 1; revision <= 2; revision++) {
            model.enqueueReply(draft("skerra-refund"))
                    .enqueueReply(critique(violated("F5", "your refund is automatic"), ok()));
        }
        assertThat(lab("revisions/skerra-good-plain").path("outcome").asString()).isEqualTo("KEPT_GOOD");

        model.respondWith(request -> ScriptedModel.reply(OK));
        assertThat(lab("critics/skerra-refund").path("clean").path("answers")).hasSize(2);
    }

    private JsonNode lab(String path) throws Exception {
        MockHttpServletResponse response = post("/lab/" + path, "");
        assertThat(response.getStatus()).isEqualTo(200);
        return Harness.JSON.readTree(response.getContentAsString());
    }

    private JsonNode notice(String strategy) throws Exception {
        MockHttpServletResponse response = post("/notices", "{\"briefId\": \"card-machines\", \"strategy\": \""
                + strategy + "\", \"startDraftId\": \"cards-good-plain\"}");
        assertThat(response.getStatus()).isEqualTo(200);
        return Harness.JSON.readTree(response.getContentAsString());
    }

    private MockHttpServletResponse post(String path, String json) throws Exception {
        return http.perform(MockMvcRequestBuilders.post(path).contentType(MediaType.APPLICATION_JSON).content(json))
                .andReturn().getResponse();
    }
}
