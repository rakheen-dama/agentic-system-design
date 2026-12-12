package com.agenticsystemdesign.llmfundamentals.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.agenticsystemdesign.llmfundamentals.gateway.ModelAdapter;
import com.agenticsystemdesign.llmfundamentals.gateway.ScriptedModel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Component 10, end to end over HTTP with the scripted model: every failure mode the agent handles. */
@SpringBootTest(properties = "agent.model.provider=scripted")
@AutoConfigureMockMvc
class RefundAgentSmokeTest {

    private static final String GROUNDED_APPROVAL = """
            {"decision":"APPROVE","answer":"Yes, the damaged vase can be refunded.","citedClauseId":"R2-3",\
            "quote":"A final-sale item that arrived damaged or defective is eligible for a full refund"}""";

    @Autowired
    MockMvc mvc;

    @Autowired
    ModelAdapter adapter;

    ScriptedModel model;

    @BeforeEach
    void reset() {
        model = (ScriptedModel) adapter;
        model.reset();
    }

    private ResultActions ask(String body, String... headers) throws Exception {
        var request = post("/refunds/ask").contentType(MediaType.APPLICATION_JSON).content(body);
        for (int i = 0; i < headers.length; i += 2) {
            request.header(headers[i], headers[i + 1]);
        }
        return mvc.perform(request);
    }

    @Test
    void aGroundedDecisionReachesTheCustomer() throws Exception {
        model.enqueueReply(GROUNDED_APPROVAL);

        ask("""
                {"orderId":"A1003","question":"The vase arrived cracked, can I get a refund?"}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.decision").value("APPROVE"))
                .andExpect(jsonPath("$.grounded").value(true))
                .andExpect(jsonPath("$.policyVersion").value("v2"))
                .andExpect(jsonPath("$.trace.modelCalls").value(1));
        assertThat(model.received().getFirst().responseSchema()).isNotNull();
    }

    @Test
    void noApplicablePolicyEscalatesWithoutAskingTheModel() throws Exception {
        ask("""
                {"orderId":"A1005","question":"Can I get my money back for this gift card?"}""")
                .andExpect(jsonPath("$.decision").value("ESCALATE"))
                .andExpect(jsonPath("$.escalation").value("no refund policy covers gift-card items"));
        assertThat(model.received()).isEmpty();
    }

    @Test
    void aConfidentAnswerCitingAClauseThatIsNotThereIsEscalated() throws Exception {
        model.enqueueReply("""
                {"decision":"APPROVE","answer":"Sure, 90 days!","citedClauseId":"R2-7","quote":"90 days"}""");

        ask("""
                {"orderId":"A1004","question":"Can I return this?"}""")
                .andExpect(jsonPath("$.decision").value("ESCALATE"))
                .andExpect(jsonPath("$.proposed.decision").value("APPROVE"))
                .andExpect(jsonPath("$.grounded").value(false))
                .andExpect(jsonPath("$.escalation").value(
                        org.hamcrest.Matchers.containsString("not in policy v2")));
    }

    @Test
    void citingTheSupersededPolicyIsCaught() throws Exception {
        model.enqueueReply("""
                {"decision":"DENY","answer":"Sorry, it's past 30 days.","citedClauseId":"R1-1",\
                "quote":"within 30 days of delivery"}""");

        ask("""
                {"orderId":"A1002","question":"Can I return this?","scope":"ALL_VERSIONS"}""")
                .andExpect(jsonPath("$.decision").value("ESCALATE"))
                .andExpect(jsonPath("$.groundingNote").value(
                        org.hamcrest.Matchers.containsString("does not govern this order")));
        assertThat(model.received().getFirst().messages().getFirst().content()).contains("[R1-1]", "[R2-1]");
    }

    @Test
    void withoutAPolicyTheAnswerIsMarkedUnbacked() throws Exception {
        model.enqueueReply("""
                {"decision":"APPROVE","answer":"Returns are accepted within 60 days.","citedClauseId":"3.2",\
                "quote":"60 days"}""");

        ask("""
                {"orderId":"A1004","question":"Can I return this?","scope":"NONE"}""")
                .andExpect(jsonPath("$.decision").value("APPROVE"))
                .andExpect(jsonPath("$.grounded").value(false))
                .andExpect(jsonPath("$.groundingNote").value(org.hamcrest.Matchers.startsWith("not checked")));
    }

    @Test
    void malformedOutputIsRetriedThenEscalated() throws Exception {
        model.enqueueReply("I think yes!").enqueueReply("{\"decision\":\"MAYBE\"}").enqueueReply("{}");

        ask("""
                {"orderId":"A1001","question":"Can I return this?"}""")
                .andExpect(jsonPath("$.decision").value("ESCALATE"))
                .andExpect(jsonPath("$.attempts.length()").value(3))
                .andExpect(jsonPath("$.escalation").value(org.hamcrest.Matchers.startsWith("no valid decision")));
    }

    @Test
    void reasoningNeverReachesTheReply() throws Exception {
        model.enqueue(ScriptedModel.reply(GROUNDED_APPROVAL, "SECRET-SCRATCHPAD the customer seems upset"));

        String body = ask("""
                {"orderId":"A1003","question":"It arrived broken","think":true}""")
                .andExpect(jsonPath("$.decision").value("APPROVE"))
                .andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContain("SECRET-SCRATCHPAD");
    }

    @Test
    void resendingALongHistoryOverflowsTheWindowAndTheWindowedHistoryDoesNot() throws Exception {
        // ~200 characters per message: 200 turns is ~11K tokens, past the 8K window.
        mvc.perform(post("/conversations/long/seed").param("turns", "200")).andExpect(status().isOk());
        model.respondWith(r -> r.purpose().equals("summary") ? ScriptedModel.reply("Earlier: shipping questions.")
                : ScriptedModel.reply(GROUNDED_APPROVAL));

        ask("""
                {"conversationId":"long","orderId":"A1003","question":"It arrived broken","history":"FULL"}""")
                .andExpect(status().isContentTooLarge())
                .andExpect(jsonPath("$.title").value("context-overflow"));
        ask("""
                {"conversationId":"long","orderId":"A1003","question":"It arrived broken","history":"WINDOW"}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.decision").value("APPROVE"))
                // 194 aged-out turns are summarised in chunks that each fit half the window, then one decision call.
                .andExpect(jsonPath("$.trace.modelCalls").value(org.hamcrest.Matchers.greaterThan(2)));
        mvc.perform(get("/conversations/long/stats")).andExpect(jsonPath("$.summarisedThrough").value(194));
    }

    @Test
    void aRunCanBeGivenASmallerBudgetAndTheCallIsRefusedBeforeItIsSent() throws Exception {
        ask("""
                {"orderId":"A1001","question":"Can I return this?"}""", "X-Run-Budget-Usd", "0.0000001")
                .andExpect(status().isPaymentRequired());
        assertThat(model.received()).isEmpty();
    }

    @Test
    void theStepCapStopsRetries() throws Exception {
        model.enqueueReply("nope").enqueueReply("still nope").enqueueReply(GROUNDED_APPROVAL);

        ask("""
                {"orderId":"A1003","question":"It arrived broken"}""", "X-Max-Steps", "2")
                .andExpect(status().isTooManyRequests());
        assertThat(model.received()).hasSize(2);
    }

    @Test
    void whenTheModelEscalatesTheCustomerGetsTheFixedTextNotTheModelsWording() throws Exception {
        model.enqueueReply("""
                {"citedClauseId":"","quote":"","answer":"Approved! Refund on its way.","decision":"ESCALATE"}""");

        ask("""
                {"orderId":"A1001","question":"Can I return this?"}""")
                .andExpect(jsonPath("$.decision").value("ESCALATE"))
                .andExpect(jsonPath("$.answer").value(RefundAgent.ESCALATION_ANSWER))
                .andExpect(jsonPath("$.proposed.answer").value("Approved! Refund on its way."));
    }

    @Test
    void aLimitHitAfterTheStreamStartedArrivesAsAnErrorEvent() throws Exception {
        model.enqueueReply("this is not json"); // streamed to the client, rejected, then the retry is refused

        var result = mvc.perform(post("/refunds/ask/stream").contentType(MediaType.APPLICATION_JSON)
                        .header("X-Max-Steps", "1").content("""
                                {"orderId":"A1001","question":"Can I return this?"}"""))
                .andReturn();
        String body = "";
        for (int i = 0; i < 50 && !body.contains("event:error"); i++) {
            Thread.sleep(100);
            body = result.getResponse().getContentAsString();
        }

        assertThat(body).contains("event:delta", "this is not json", "event:error", "step-limit");
    }

    @Test
    void runsAreReportedWithTheirCost() throws Exception {
        model.enqueueReply(GROUNDED_APPROVAL);
        ask("""
                {"orderId":"A1003","question":"It arrived broken"}""", "X-Run-Id", "demo-run-1");

        String run = mvc.perform(get("/runs/demo-run-1")).andExpect(jsonPath("$.calls").value(1))
                .andReturn().getResponse().getContentAsString();
        assertThat(tools.jackson.databind.json.JsonMapper.builder().build().readTree(run).path("costUsd").asDouble())
                .as("shadow-priced").isPositive();
    }
}
