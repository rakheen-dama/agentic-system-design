package com.agenticsystemdesign.agentsandharnesses;

import static com.agenticsystemdesign.agentsandharnesses.support.ScriptedModel.call;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.agenticsystemdesign.agentsandharnesses.context.ContextBuilder;
import com.agenticsystemdesign.agentsandharnesses.context.ContextView;
import com.agenticsystemdesign.agentsandharnesses.context.RunRecord;
import com.agenticsystemdesign.agentsandharnesses.contracts.AgentRunWorkflow;
import com.agenticsystemdesign.agentsandharnesses.contracts.ChatMessage;
import com.agenticsystemdesign.agentsandharnesses.contracts.Decision;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunOutcome;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunView;
import com.agenticsystemdesign.agentsandharnesses.contracts.TaskSpec;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolCall;
import com.agenticsystemdesign.agentsandharnesses.support.HarnessTestSupport;
import com.agenticsystemdesign.agentsandharnesses.support.ScriptedModel;
import com.agenticsystemdesign.agentsandharnesses.support.Specs;
import io.temporal.client.WorkflowClient;
import java.time.Duration;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * C14, what the model sees (component 4). The run record keeps everything, append-only; what the model is shown each
 * turn is a view derived from it. A test log too long for the prompt is stored as an artifact, and the model gets an
 * excerpt with its failures and a reference it can page through. When the prompt passes 60% of the window (the
 * estimate calibrated by the provider's last real count), and folding frees at least 10% of it, older exchanges
 * become a progress note written by code from the record: it keeps every decision and every failed attempt, so the
 * model doesn't try a failed edit again. ISSUE-103: Money.format rounds down.
 */
class ContextTest extends HarnessTestSupport {

    private static final String WRONG_EDIT = "{\"path\":\"src/shop/Money.java\","
            + "\"old_text\":\"setScale(2, RoundingMode.FLOOR)\",\"new_text\":\"setScale(2, RoundingMode.HALF_UP)\"}";
    private static final String RIGHT_EDIT = "{\"path\":\"src/shop/Money.java\","
            + "\"old_text\":\"setScale(2, RoundingMode.DOWN)\",\"new_text\":\"setScale(2, RoundingMode.HALF_UP)\"}";

    @Autowired ContextBuilder contexts;
    @Autowired RunRecord record;

    @Test
    void aLongTestLogBecomesAnArtifactAndCompactionKeepsTheFailedEdit() {
        String runId = newTaskId();
        String log = runId + ":2"; // the first tool result's seq: task 0, reply 1, result 2
        model.use(ScriptedModel.script()
                .call("run_tests", "{}")
                .calls(page(log, 1), page(log, 61), page(log, 121), page(log, 181))
                .saysAndCalls("Money.format rounds the wrong way; switching it to HALF_UP.",
                        call("edit_file", WRONG_EDIT))
                .calls(read("test/shop/Tests.java"), read("test/shop/CheckoutTests.java"),
                        read("test/shop/MoneyTests.java"), read("src/shop/Basket.java"))
                .calls(read("src/shop/Receipt.java"), read("src/shop/Checkout.java"), read("src/shop/Money.java"),
                        read("src/shop/DiscountPolicy.java"))
                .call("edit_file", RIGHT_EDIT)
                .call("run_tests", "{\"name_prefix\":\"money.format_rounds\"}")
                .finishes("Money.format rounded down; it rounds half up now, like the amount charged."));
        TaskSpec spec = Specs.maintainerTask(runId, "ISSUE-103");
        AgentRunWorkflow run = newRun(runId);
        WorkflowClient.start(run::run, spec);

        RunView waiting = await().atMost(Duration.ofMinutes(3)).pollInterval(Duration.ofMillis(200))
                .until(run::view, v -> v.phase() == RunView.Phase.AWAITING_APPROVAL
                        || v.phase() == RunView.Phase.FINISHED);
        assertThat(waiting.phase()).as("ended early: %s", waiting.outcome()).isEqualTo(RunView.Phase.AWAITING_APPROVAL);
        List<ModelRequest> requests = model.requests(runId);
        List<RunRecord.Entry> entries = record.all(runId);

        // The whole log (200+ lines, nearly all PASS) is an artifact; the model got an excerpt: a reference, the head,
        // the tail and every failure, under the threshold. It pages through the rest with read_artifact.
        String excerpt = resultFor(requests.get(1).messages(), "call_1_1");
        assertThat(excerpt).startsWith("[artifact ref=\"" + log + "\": the run_tests result is ")
                .contains("FAIL money.format_rounds_half_up").contains("FAIL receipt.line_matches_charge")
                .doesNotContain("PASS money.format_cents_100");
        assertThat(excerpt.length()).isLessThan(2400);
        String stored = jdbc.sql("select content from artifacts where id = ? and run_id = ?").params(log, runId)
                .query(String.class).single();
        assertThat(stored).hasSizeGreaterThan(2400).contains("PASS money.format_cents_100");
        assertThat(resultFor(requests.get(2).messages(), "call_2_2")).startsWith("lines 61-120 of ");

        // Compaction fired once the calibrated prompt passed 60% of the window, and folding freed more than 10%.
        List<Integer> replySeqs = entries.stream().filter(e -> e.role() == RunRecord.Role.ASSISTANT)
                .map(RunRecord.Entry::seq).toList();
        assertThat(replySeqs).hasSize(requests.size());
        int foldTurn = 0;
        while (progressNote(requests.get(foldTurn)) == null) {
            foldTurn++;
        }
        int window = contexts.window();
        ContextView before = whole(runId, replySeqs.get(foldTurn - 1), spec);
        ContextView whole = whole(runId, replySeqs.get(foldTurn), spec);
        ContextView folded = contexts.build(runId, replySeqs.get(foldTurn), spec.scope(), false,
                spec.limits().maxTurns());
        assertThat(before.calibratedTokens()).isLessThanOrEqualTo((int) (0.6 * window));
        assertThat(whole.calibration()).isLessThan(1.0); // the raw count errs high; the last real count scales it
        assertThat(whole.calibratedTokens()).isGreaterThan((int) (0.6 * window));
        assertThat(whole.calibratedTokens() - folded.calibratedTokens()).isGreaterThanOrEqualTo((int) (0.1 * window));
        assertThat(requests.get(foldTurn).messages()).isEqualTo(folded.messages()); // the view is what it was sent

        // The note keeps the decision and the failed edit (with why it failed), so the model won't try it again.
        String note = folded.progressNote();
        // What the model and the tools wrote is quoted as JSON strings: data, never the harness's own words.
        assertThat(note).contains("Files touched: \"src/shop/Money.java\"")
                .contains("you wrote: \"Money.format rounds the wrong way; switching it to HALF_UP.\"")
                .contains("edit_file \"path\"=\"src/shop/Money.java\", \"old_text\"=\"setScale(2, RoundingMode.FLOOR)\", "
                        + "\"new_text\"=\"setScale(2, RoundingMode.HALF_UP)\" -> \"Error: old_text was not found in "
                        + "src/shop/Money.java.")
                .contains("run_tests -> \"[artifact ref=\\\"" + log)
                .doesNotContain("PASS money.format_cents_100");
        // Hysteresis: later turns, back under the threshold, keep the same note, so their prefix stays cached.
        assertThat(requests.subList(foldTurn, requests.size())).allSatisfy(r ->
                assertThat(progressNote(r)).isEqualTo(note));
        assertThat(requests).allSatisfy(r -> assertThat(r.messages().subList(0, r.stablePrefixMessages()))
                .isEqualTo(requests.getFirst().messages().subList(0, 2)));

        // The record itself is untouched: every seq still there, in full, the log's excerpt pointing at its artifact.
        assertThat(entries).extracting(RunRecord.Entry::seq)
                .containsExactlyElementsOf(IntStream.rangeClosed(0, entries.getLast().seq())
                        .boxed().toList());
        assertThat(entries.get(2).artifactId()).isEqualTo(log);
        assertThat(entries.get(2).content()).isEqualTo(excerpt);
        assertThat(entries.stream().filter(e -> e.content().startsWith("lines 1-60 of "))).hasSize(1);

        run.decide(new Decision(waiting.pendingProposal().snapshotHash(), Specs.ANA, true, "ship it"));
        assertThat(result(runId).status()).isEqualTo(RunOutcome.Status.DONE);
    }

    /** The view with every exchange verbatim: a run with no turns left never folds (it couldn't earn it back). */
    private ContextView whole(String runId, int replySeq, TaskSpec spec) {
        return contexts.build(runId, replySeq, spec.scope(), false, 1);
    }

    /** The progress note a request carried (right after the prefix), or null. */
    private static String progressNote(ModelRequest request) {
        List<ChatMessage> messages = request.messages();
        String candidate = messages.size() > request.stablePrefixMessages()
                ? messages.get(request.stablePrefixMessages()).content() : "";
        return candidate.startsWith("Progress note from the harness") ? candidate : null;
    }

    private static ToolCall page(String ref, int from) {
        return call("read_artifact", "{\"ref\":\"" + ref + "\",\"from_line\":" + from + ",\"to_line\":" + (from + 59)
                + "}");
    }

    private static ToolCall read(String path) {
        return call("read_file", "{\"path\":\"" + path + "\"}");
    }

    private static String resultFor(List<ChatMessage> messages, String callId) {
        return messages.stream().filter(m -> callId.equals(m.toolCallId())).findFirst().orElseThrow().content();
    }
}
