package com.agenticsystemdesign.agentsandharnesses;

import static com.agenticsystemdesign.agentsandharnesses.support.ScriptedModel.call;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.data.Offset.offset;
import static org.awaitility.Awaitility.await;

import com.agenticsystemdesign.agentsandharnesses.contracts.AgentRunWorkflow;
import com.agenticsystemdesign.agentsandharnesses.contracts.ChatMessage;
import com.agenticsystemdesign.agentsandharnesses.contracts.Decision;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelCallException;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunOutcome;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunView;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolName;
import com.agenticsystemdesign.agentsandharnesses.contracts.TraceEvent;
import com.agenticsystemdesign.agentsandharnesses.contracts.Trace;
import com.agenticsystemdesign.agentsandharnesses.support.HarnessTestSupport;
import com.agenticsystemdesign.agentsandharnesses.support.ScriptedModel;
import com.agenticsystemdesign.agentsandharnesses.support.Specs;
import io.temporal.api.enums.v1.EventType;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * C3-C6, when a run stops (component 2, with the gateway's money rules, component 3). A model can't be trusted to
 * stop, so the harness owns every limit, decided by workflow code from what it counted and frozen at intake: time
 * (two deadlines on active time, as durable timers), turns, money (each attempt priced at its worst case before it
 * is sent, retries included; a call that never came back counted at all it could spend) and repeats (the same call getting the same answer on the same workspace).
 */
class RunLimitsTest extends HarnessTestSupport {

    @Autowired Trace trace;

    /** C3. Real seconds: time skipping stands still while an activity runs, and the deadline is mid-call. */
    @Test
    void theRunWrapsUpAtTheSoftDeadlineAndStopsAtTheHardOneMidCall() {
        model.use(ScriptedModel.script()
                .call("read_file", "{\"path\":\"src/shop/Checkout.java\"}").takes(Duration.ofMillis(1500))
                .slowUntilCancelled());
        String runId = newTaskId();
        AgentRunWorkflow run = start(Specs.maintainerTask(runId, "ISSUE-101", Specs.limits(20, 1, 5, 0.50)));

        RunOutcome outcome = awaitEnd(run, runId);

        // The soft deadline passed during the first turn: the next one was asked to wrap up, in the run record.
        assertThat(ScriptedModel.contents(model.requests(runId).get(1)))
                .anyMatch(m -> m.contains("Time is nearly up: wrap up now and call finish_task"));
        assertThat(jdbc.sql("select content from run_messages where run_id = ? and role = 'harness'").param(runId)
                .query(String.class).list()).anyMatch(m -> m.startsWith("Time is nearly up"));
        // The hard one cancelled the model call in flight, and the run waited until it had stopped.
        assertThat(outcome.status()).isEqualTo(RunOutcome.Status.INCOMPLETE);
        assertThat(outcome.summary()).isEqualTo("stopped: HARD_DEADLINE");
        assertThat(events(runId, EventType.EVENT_TYPE_ACTIVITY_TASK_CANCEL_REQUESTED)).hasSize(1);
        assertThat(events(runId, EventType.EVENT_TYPE_ACTIVITY_TASK_CANCELED)).hasSize(1);
        // Nobody can say what a call cut off mid-flight spent: the budget counts all it was allowed. The spend reported
        // is what the trace metered, the cut-off try included at its worst case.
        assertThat(outcome.reservedUsd()).isCloseTo(0.50, offset(1e-9));
        List<TraceEvent> metered = trace.events(runId).stream()
                .filter(e -> e.kind() == TraceEvent.Kind.MODEL_CALL).toList();
        assertThat(metered).extracting(TraceEvent::status).containsExactly("ok", "failed");
        assertThat(outcome.spendUsd()).isCloseTo(metered.stream().mapToDouble(TraceEvent::costUsd).sum(),
                offset(1e-6)).isLessThan(0.01);
        // The findings were saved anyway.
        assertThat(savedOutcome(runId)).contains("stopped: HARD_DEADLINE").contains("read_file src/shop/Checkout.java");

        // The turn cap: three turns, then the run stops, however busy the model still is.
        model.use(ScriptedModel.script()
                .call("read_file", "{\"path\":\"src/shop/Checkout.java\"}")
                .call("read_file", "{\"path\":\"src/shop/DiscountPolicy.java\"}")
                .call("read_file", "{\"path\":\"src/shop/Basket.java\"}")
                .call("read_file", "{\"path\":\"src/shop/Money.java\"}"));
        String capped = newTaskId();
        RunOutcome atCap = awaitEnd(start(Specs.maintainerTask(capped, "ISSUE-101", Specs.limits(3, 180, 240, 0.50))),
                capped);
        assertThat(atCap.summary()).isEqualTo("stopped: TURN_CAP");
        assertThat(atCap.turns()).isEqualTo(3);
        assertThat(model.requests(capped)).hasSize(3);
    }

    /** C4. In-memory server: three days of waiting take a few milliseconds of time skipping. */
    @Test
    void waitingForApprovalDoesNotCountAgainstTheRunsTime() {
        model.use(ScriptedModel.script()
                .calls(call("edit_file", rate("10", "0.10")), call("edit_file", rate("25", "0.25")))
                .finishes("SAVE10 and SAVE25 are fractions now."));
        String runId = newTaskId();
        AgentRunWorkflow run = start(Specs.maintainerTask(runId, "ISSUE-101"));
        RunView waiting = await().atMost(Duration.ofMinutes(3)).pollInterval(Duration.ofMillis(200))
                .until(run::view, v -> v.phase() == RunView.Phase.AWAITING_APPROVAL
                        || v.phase() == RunView.Phase.FINISHED);
        assertThat(waiting.phase()).as("ended early: %s", waiting.outcome()).isEqualTo(RunView.Phase.AWAITING_APPROVAL);
        // The deadline timers were cancelled when the work paused: the wait's own timer is the only one open.
        assertThat(openTimers(runId)).isEqualTo(1);

        long before = temporal.currentTimeMillis();
        temporal.sleep(Duration.ofDays(3));

        // Three days later, far past the 4-minute hard deadline: still waiting, and no active time used.
        assertThat(temporal.currentTimeMillis() - before).isGreaterThanOrEqualTo(Duration.ofDays(3).toMillis());
        RunView later = run.view();
        assertThat(later.phase()).isEqualTo(RunView.Phase.AWAITING_APPROVAL);
        assertThat(later.activeSeconds()).isEqualTo(waiting.activeSeconds())
                .isLessThan(waiting.limits().hardDeadlineSeconds());

        // Approved: the run carries on with the time it had left, and publishes.
        String hash = waiting.pendingProposal().snapshotHash();
        run.decide(new Decision(hash, Specs.ANA, true, "back from holiday"));
        RunOutcome outcome = result(runId);
        assertThat(outcome.status()).isEqualTo(RunOutcome.Status.DONE);
        assertThat(outcome.summary()).startsWith("published " + hash);
    }

    /** C5. */
    @Test
    void theRunNeverSpendsMoreThanItsBudgetEvenWhenACallIsRetried() {
        // About 2.5 worst cases: a try reserves its estimated input plus 1,024 reply tokens, $0.0006-0.0008 here.
        double budget = 0.0016;
        model.use(ScriptedModel.script()
                .fails(ModelCallException.Kind.SERVER_ERROR)       // may have been billed: the workflow retries it
                .call("read_file", "{\"path\":\"src/shop/Checkout.java\"}")
                .call("read_file", "{\"path\":\"src/shop/DiscountPolicy.java\"}")
                .call("read_file", "{\"path\":\"src/shop/Basket.java\"}")
                .call("read_file", "{\"path\":\"src/shop/Money.java\"}")
                .call("read_file", "{\"path\":\"src/shop/Receipt.java\"}")
                .call("read_file", "{\"path\":\"src/shop/Invoice.java\"}")
                .call("read_file", "{\"path\":\"src/shop/Shipping.java\"}")
                .call("read_file", "{\"path\":\"src/shop/PriceTag.java\"}")
                .call("read_file", "{\"path\":\"test/shop/CheckoutTests.java\"}")
                .call("read_file", "{\"path\":\"test/shop/MoneyTests.java\"}")
                .call("read_file", "{\"path\":\"test/shop/ReceiptTests.java\"}")
                .call("read_file", "{\"path\":\"test/shop/Tests.java\"}"));
        String runId = newTaskId();
        start(Specs.maintainerTask(runId, "ISSUE-101", Specs.limits(20, 180, 240, budget)));
        RunOutcome outcome = result(runId);

        assertThat(outcome.status()).isEqualTo(RunOutcome.Status.BUDGET);
        List<TraceEvent> calls = trace.events(runId).stream().filter(e -> e.kind() == TraceEvent.Kind.MODEL_CALL)
                .toList();
        // The first try failed after it may have been billed: charged at its worst case, never at zero.
        TraceEvent failed = calls.getFirst();
        assertThat(failed.status()).isEqualTo("failed");
        assertThat(failed.attempt()).isEqualTo(1);
        assertThat(failed.costUsd()).isPositive();
        // The workflow's next attempt at that turn was given what was left after that charge: fewer tries fit.
        TraceEvent retried = calls.get(1);
        assertThat(retried.seq()).isEqualTo(failed.seq());
        assertThat(retried.attempt()).isEqualTo(2);
        assertThat(retried.status()).isEqualTo("ok");
        assertThat(triesAllowed(retried)).isLessThan(triesAllowed(failed));
        // Every call the model received is metered, and what was metered stayed within the budget.
        assertThat(calls).hasSize(model.calls());
        assertThat(calls.stream().mapToDouble(TraceEvent::costUsd).sum()).isLessThanOrEqualTo(budget);
        // The call that no longer fitted was never sent, and cost nothing: the run stopped within its budget, and
        // reports what was metered.
        assertThat(outcome.spendUsd()).isCloseTo(calls.stream().mapToDouble(TraceEvent::costUsd).sum(), offset(1e-5))
                .isLessThanOrEqualTo(budget);
        assertThat(outcome.reservedUsd()).isCloseTo(outcome.spendUsd(), offset(1e-5));
        long answered = calls.stream().filter(c -> c.status().equals("ok")).count();
        assertThat(outcome.turns()).as("every answered turn, plus the one the gateway refused to send")
                .isEqualTo(answered + 1);
        // Its findings were saved: what it read before the money ran out.
        assertThat(savedOutcome(runId)).startsWith("BUDGET stopped: BUDGET").contains("read_file src/shop/Checkout.java");
    }

    /** C6. */
    @Test
    void callingTheSameToolForTheSameResultIsStoppedButRerunningTestsAfterAnEditIsNot() {
        var sameRead = call("read_file", "{\"path\":\"src/shop/DiscountPolicy.java\"}");
        model.use(ScriptedModel.script().repeat(5, sameRead));
        String looping = newTaskId();
        start(Specs.findingsOnly(looping, "ISSUE-101", Specs.limits(), ToolName.READ_FILE, ToolName.FINISH_TASK));
        RunOutcome stopped = result(looping);

        // The third time the harness says so; the fifth time it stops the run.
        assertThat(stopped.summary()).isEqualTo("stopped: REPEATS");
        List<ModelRequest> asked = model.requests(looping);
        assertThat(asked).hasSize(5);
        assertThat(harnessNotes(asked.get(2))).isEmpty();
        assertThat(harnessNotes(asked.get(3)))
                .containsExactly("Harness: call_3_1: the same call gave the same result 3 times. Try something different.");

        // Running the tests again after an edit is progress, even when they print the same thing: the workspace
        // changed, so it is not the same call.
        var runTests = call("run_tests", "{\"name_prefix\":\"checkout\"}");
        model.use(ScriptedModel.script()
                .calls(runTests)
                .call("edit_file", comment("public final class Checkout {", "public final class Checkout { // 1"))
                .calls(runTests)
                .call("edit_file", comment("public final class Checkout { // 1", "public final class Checkout { // 2"))
                .calls(runTests)
                .finishes("The tests fail the same way after each edit: the comments changed nothing."));
        String progressing = newTaskId();
        start(Specs.findingsOnly(progressing, "ISSUE-101", Specs.limits(), ToolName.RUN_TESTS, ToolName.EDIT_FILE,
                ToolName.FINISH_TASK));
        RunOutcome done = result(progressing);

        assertThat(done.status()).as(done.summary()).isEqualTo(RunOutcome.Status.DONE);
        List<ModelRequest> requests = model.requests(progressing);
        List<ChatMessage> seen = requests.getLast().messages();
        assertThat(List.of(result(seen, "call_1_1"), result(seen, "call_3_1"), result(seen, "call_5_1")))
                .allMatch(r -> r.equals(result(seen, "call_1_1")));
        assertThat(requests).allMatch(r -> harnessNotes(r).isEmpty());
    }

    private RunOutcome awaitEnd(AgentRunWorkflow run, String runId) {
        await().atMost(Duration.ofMinutes(1)).pollInterval(Duration.ofMillis(100))
                .until(() -> run.view().phase() == RunView.Phase.FINISHED);
        return result(runId);
    }

    private String savedOutcome(String runId) {
        return jdbc.sql("select status || ' ' || summary || ' ' || findings::text from run_outcomes where run_id = ?")
                .param(runId).query(String.class).single();
    }

    private static int triesAllowed(TraceEvent call) {
        return Integer.parseInt(call.detail().replaceAll("^try \\d+/(\\d+).*$", "$1"));
    }

    /** The harness's notes the model was shown in this request. */
    private static List<String> harnessNotes(ModelRequest request) {
        return request.messages().stream()
                .filter(m -> m.role() == ChatMessage.Role.USER && m.content().startsWith("Harness: "))
                .map(ChatMessage::content).toList();
    }

    private static String result(List<ChatMessage> messages, String callId) {
        return messages.stream().filter(m -> callId.equals(m.toolCallId())).findFirst().orElseThrow().content();
    }

    private static String rate(String from, String to) {
        return "{\"path\":\"src/shop/DiscountPolicy.java\",\"old_text\":\"new BigDecimal(\\\"" + from
                + "\\\")\",\"new_text\":\"new BigDecimal(\\\"" + to + "\\\")\"}";
    }

    private static String comment(String from, String to) {
        return "{\"path\":\"src/shop/Checkout.java\",\"old_text\":\"" + from + "\",\"new_text\":\"" + to + "\"}";
    }
}
