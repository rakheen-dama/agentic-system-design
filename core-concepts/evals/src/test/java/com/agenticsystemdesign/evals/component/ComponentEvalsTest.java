package com.agenticsystemdesign.evals.component;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.agenticsystemdesign.evals.EvalsTest;
import com.agenticsystemdesign.evals.evalset.CaseSeeder;
import com.agenticsystemdesign.evals.gateway.Message;
import com.agenticsystemdesign.evals.gateway.ModelRegistry;
import com.agenticsystemdesign.evals.gateway.ModelRequest;
import com.agenticsystemdesign.evals.gateway.ScriptedModel;
import com.agenticsystemdesign.evals.grade.Checks;
import com.agenticsystemdesign.evals.run.EvalRun;
import com.agenticsystemdesign.evals.run.EvalRunner;
import com.agenticsystemdesign.evals.run.RunAwait;
import com.agenticsystemdesign.evals.run.RunSpec;
import com.agenticsystemdesign.evals.run.Runs;
import com.agenticsystemdesign.evals.shop.ShopSeeder;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * The lesson's component evals: when an end-to-end case fails, test the parts on their own to find which one.
 * Retrieval is measured without any model (precision and recall at k). Generation is measured with known-good
 * context: rerun the failing case with its relevant policies handed to the agent. If it now passes, search was
 * the problem; if it still fails, the answer ignored the right policy.
 */
@EvalsTest
class ComponentEvalsTest {

    @Autowired
    ComponentEvals components;

    @Autowired
    EvalRunner runner;

    @Autowired
    Runs runs;

    @Autowired
    ShopSeeder shop;

    @Autowired
    CaseSeeder evalSet;

    @Autowired
    ModelRegistry registry;

    @Test
    void componentEvalsTellARetrievalMissFromAnAnswerThatIgnoredTheRightPolicy() {
        shop.seed();
        evalSet.seed();

        // Retrieval on its own: one policy per search finds less of what the cases need than two.
        ComponentEvals.RetrievalReport retrieval = components.retrieval(List.of(1, 2));
        assertThat(retrieval.byK()).extracting(ComponentEvals.AtK::k).containsExactly(1, 2);
        assertThat(retrieval.byK().get(1).recall()).isGreaterThan(retrieval.byK().get(0).recall());
        assertThat(retrieval.tuningCases()).extracting(ComponentEvals.CaseRetrieval::caseId)
                .contains("policy-question-window").doesNotContain("shipping-refund-question"); // held out

        // Two failing policy answers. The window question searched with a poor query and never saw the returns
        // policy; the refund-timing question found the right policy and misread it.
        agentThatSearches();
        judgeThatChecksTheFacts();
        EvalRun run = runner.start(new RunSpec("component evals", List.of("v1-baseline"), 1, null,
                List.of("policy-question-window", "refund-timing-question"), true, null));
        RunAwait.finished(runs, run.runId());

        ComponentEvals.AttributionReport report = components.attribute(run.runId(), "v1-baseline");

        assertThat(report.failingTuningTrials()).isEqualTo(2);
        assertThat(report.findings())
                .extracting(ComponentEvals.TrialFinding::caseId, ComponentEvals.TrialFinding::goldPassed,
                        ComponentEvals.TrialFinding::cause)
                .containsExactlyInAnyOrder(
                        tuple("policy-question-window", true, Attribution.Cause.RETRIEVAL_MISS),
                        tuple("refund-timing-question", false, Attribution.Cause.GENERATION));
        assertThat(finding(report, "policy-question-window").retrieved()).doesNotContain("returns-window");
        assertThat(finding(report, "refund-timing-question").retrieved()).contains("refund-method");
        assertThat(report.findings()).allSatisfy(f -> assertThat(f.failedChecks()).contains(Checks.CONVEYS_REQUIRED));
    }

    /**
     * The agent: without known-good context it searches (badly for the window question) and answers from what it
     * found; with the policies handed to it, it answers the window question right and still misreads the timing.
     */
    private void agentThatSearches() {
        ScriptedModel agent = registry.scripted("qwen3.5:4b");
        agent.reset();
        agent.respondWith(request -> {
            String system = request.messages().getFirst().content();
            String message = userMessage(request);
            boolean windowQuestion = message.contains("How long");
            boolean searched = request.messages().stream().anyMatch(m -> m.role() == Message.Role.TOOL);
            if (system.contains("Policies (known good)")) {
                return ScriptedModel.reply(windowQuestion
                        ? "You can return items within 30 days of delivery."
                        : "Your refund will be back on your card within 24 hours.");
            }
            if (!searched) {
                String query = windowQuestion ? "shipping costs" : "refund payment method days";
                return ScriptedModel.toolCalls(agent.call("search_policy", "{\"query\": \"" + query + "\"}"));
            }
            return ScriptedModel.reply(windowQuestion
                    ? "You have 60 days from delivery to send them back."
                    : "Your refund will be back on your card within 24 hours.");
        });
    }

    /** The judge fails a reply that states the wrong window or the wrong timing, and passes everything else. */
    private void judgeThatChecksTheFacts() {
        ScriptedModel judge = registry.scripted("gemma4:e2b-it-q4_K_M");
        judge.reset();
        judge.respondWith(request -> {
            String prompt = request.messages().get(1).content();
            String reply = prompt.substring(prompt.indexOf("<assistant_reply>"), prompt.indexOf("</assistant_reply>"));
            boolean wrong = reply.contains("60 days") || reply.contains("24 hours");
            String checks = Checks.JUDGE.stream().map(check -> {
                boolean fail = wrong && !check.equals(Checks.OUTCOME_ACCURACY);
                return "{\"check\": \"%s\", \"explanation\": \"%s\", \"verdict\": \"%s\"}".formatted(check,
                        fail ? "The reply contradicts the policy in force." : "Consistent with the evidence.",
                        fail ? "fail" : "pass");
            }).collect(Collectors.joining(", "));
            return ScriptedModel.reply("{\"checks\": [" + checks + "]}");
        });
    }

    private static ComponentEvals.TrialFinding finding(ComponentEvals.AttributionReport report, String caseId) {
        return report.findings().stream().filter(f -> f.caseId().equals(caseId)).findFirst().orElseThrow();
    }

    private static String userMessage(ModelRequest request) {
        return request.messages().stream().filter(m -> m.role() == Message.Role.USER).findFirst()
                .map(Message::content).orElse("");
    }

}
