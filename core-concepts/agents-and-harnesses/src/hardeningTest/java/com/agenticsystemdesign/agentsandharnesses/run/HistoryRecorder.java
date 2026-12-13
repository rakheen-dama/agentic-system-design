package com.agenticsystemdesign.agentsandharnesses.run;

import static com.agenticsystemdesign.agentsandharnesses.support.ScriptedModel.call;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.agenticsystemdesign.agentsandharnesses.contracts.AgentRunWorkflow;
import com.agenticsystemdesign.agentsandharnesses.contracts.Audience;
import com.agenticsystemdesign.agentsandharnesses.contracts.Decision;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelCallException;
import com.agenticsystemdesign.agentsandharnesses.contracts.Requester;
import com.agenticsystemdesign.agentsandharnesses.contracts.Role;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunOutcome;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunView;
import com.agenticsystemdesign.agentsandharnesses.contracts.TaskSpec;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolName;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolScope;
import com.agenticsystemdesign.agentsandharnesses.support.HarnessTestSupport;
import com.agenticsystemdesign.agentsandharnesses.support.PublishCrash;
import com.agenticsystemdesign.agentsandharnesses.support.ScriptedModel;
import com.agenticsystemdesign.agentsandharnesses.support.Specs;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowFailedException;
import io.temporal.client.WorkflowStub;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.EnumSet;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Records the histories {@link HistoryReplayHardeningTest} replays: representative runs on the scripted model, each
 * written as JSON to {@code src/hardeningTest/resources/histories/}. Off unless {@code RECORD_HISTORIES=true} (see
 * that test for the command). Together the scenarios walk every path of the workflow code: parallel reads and a
 * refused call, a subagent (parent and child), verification NOT_FIXED, approval with a publish retried after a crash,
 * a base that moved (rebase, re-verify, a second approval), a cancellation while waiting, the hard deadline cutting
 * a model call short, the budget stopping a run after a model attempt the workflow retried, a tool call the model
 * garbled past parsing (told, then repaired), and a run that waited for a slot and was cancelled during its model
 * call.
 */
@EnabledIfEnvironmentVariable(named = "RECORD_HISTORIES", matches = "true")
class HistoryRecorder extends HarnessTestSupport {

    static final String FOLDER = "histories";
    /** The workflow id of each recorded history; each file is named after its workflow id. */
    static final List<String> WORKFLOW_IDS = List.of("history.investigation", "history.subagent",
            "history.subagent~investigate-1", "history.not-fixed", "history.published-after-a-crash",
            "history.base-moved", "history.cancelled-while-waiting", "history.deadline", "history.budget",
            "history.garbled", "history.waited-for-a-slot");

    private static final Path OUT = Path.of("src/hardeningTest/resources", FOLDER);
    private static final ScriptedModel.Script FIX = ScriptedModel.script()
            .calls(call("edit_file", discount("10", "0.10")), call("edit_file", discount("25", "0.25")))
            .finishes("SAVE10 and SAVE25 are fractions now: 0.10 and 0.25.");

    @Autowired PublishCrash publishCrash;

    @Test
    void recordRepresentativeRuns() throws Exception {
        Files.createDirectories(OUT);

        model.use(ScriptedModel.script()
                .calls(call("read_file", "{\"path\":\"src/shop/Checkout.java\"}"),
                        call("search_code", "{\"query\":\"rateFor\"}"))
                .call("edit_file", "{\"path\":\"src/shop/Checkout.java\",\"action\":\"delete\"}")
                .finishes("DiscountPolicy.rateFor returns 10 for SAVE10, not 0.10."));
        String investigation = start("investigation", triagerTask(ToolName.READ_FILE, ToolName.SEARCH_CODE,
                ToolName.INVESTIGATE, ToolName.FINISH_TASK));
        assertThat(result(investigation).status()).isEqualTo(RunOutcome.Status.DONE);
        save(investigation);

        model.use(ScriptedModel.script()
                .call("investigate", "{\"question\":\"Where does the discount rate come from?\"}")
                .finishes("The rate is a percentage used as a fraction."));
        model.useForSubagents(ScriptedModel.script()
                .call("read_file", "{\"path\":\"src/shop/DiscountPolicy.java\"}")
                .says("DiscountPolicy.rateFor returns 10 for SAVE10."));
        String subagent = start("subagent", triagerTask(ToolName.READ_FILE, ToolName.INVESTIGATE,
                ToolName.FINISH_TASK));
        assertThat(result(subagent).status()).isEqualTo(RunOutcome.Status.DONE);
        save(subagent);
        save(subagent + "~investigate-1");

        model.use(ScriptedModel.script().call("edit_file", discount("10", "0.10")).finishes("SAVE10 fixed."));
        String notFixed = start("not-fixed", Specs.maintainerTask("x", "ISSUE-101"));
        assertThat(result(notFixed).status()).isEqualTo(RunOutcome.Status.NOT_FIXED);
        save(notFixed);

        model.use(FIX);
        String published = start("published-after-a-crash", Specs.maintainerTask("x", "ISSUE-101"));
        publishCrash.crashOnceAfterCommit();
        approve(published, awaitProposal(published, null));
        assertThat(result(published).status()).isEqualTo(RunOutcome.Status.DONE);
        save(published);

        resetShop();
        model.use(FIX);
        String baseMoved = start("base-moved", Specs.maintainerTask("x", "ISSUE-101"));
        String first = awaitProposal(baseMoved, null);
        http().perform(post("/demo/code-host/merge").header("X-User", "ana").param("touch", "unrelated")).andExpect(status().isOk());
        approve(baseMoved, first);
        approve(baseMoved, awaitProposal(baseMoved, first));
        assertThat(result(baseMoved).status()).isEqualTo(RunOutcome.Status.DONE);
        save(baseMoved);

        resetShop();
        model.use(FIX);
        String cancelled = start("cancelled-while-waiting", Specs.maintainerTask("x", "ISSUE-101"));
        awaitProposal(cancelled, null);
        WorkflowStub stub = client.newUntypedWorkflowStub(cancelled);
        stub.cancel();
        try {
            stub.getResult(RunOutcome.class);
        } catch (WorkflowFailedException expected) {
            // a cancelled run ends with its outcome saved and its slot released, then reports the cancellation
        }
        save(cancelled);

        // Real seconds: the hard deadline cancels the model call in flight.
        model.use(ScriptedModel.script()
                .call("read_file", "{\"path\":\"src/shop/Checkout.java\"}").takes(Duration.ofMillis(1500))
                .slowUntilCancelled());
        String deadline = start("deadline", Specs.maintainerTask("x", "ISSUE-101", Specs.limits(20, 1, 3, 0.50)));
        assertThat(result(deadline).summary()).isEqualTo("stopped: HARD_DEADLINE");
        save(deadline);

        // A model attempt fails after it may have been billed: the workflow pauses and tries again with what is left,
        // then the budget stops the run.
        ScriptedModel.Script reads = ScriptedModel.script().fails(ModelCallException.Kind.SERVER_ERROR);
        for (String file : List.of("Checkout", "DiscountPolicy", "Basket", "Money", "Receipt", "Invoice")) {
            reads.call("read_file", "{\"path\":\"src/shop/" + file + ".java\"}");
        }
        model.use(reads);
        String budget = start("budget", Specs.maintainerTask("x", "ISSUE-101", Specs.limits(20, 180, 240, 0.0016)));
        assertThat(result(budget).status()).isEqualTo(RunOutcome.Status.BUDGET);
        save(budget);

        // The model garbles a tool call past parsing (Ollama fails the request): the turn is charged and over, the
        // model is told, and its next turn reads a file and finishes.
        model.use(ScriptedModel.script().fails(ModelCallException.Kind.MALFORMED_TOOL_CALL)
                .call("read_file", "{\"path\":\"src/shop/DiscountPolicy.java\"}")
                .finishes("DiscountPolicy.rateFor returns 10 for SAVE10, not 0.10."));
        String garbled = start("garbled", triagerTask(ToolName.READ_FILE, ToolName.FINISH_TASK));
        assertThat(result(garbled).status()).isEqualTo(RunOutcome.Status.DONE);
        save(garbled);

        // Both of ana's slots are taken (agent.admission.slots-per-requester: 2): the third run waits, retrying,
        // gets a slot when the others are cancelled, and is itself cancelled during its model call.
        model.use(ScriptedModel.script().slowUntilCancelled());
        String blockerA = start("blocker-a", Specs.maintainerTask("x", "ISSUE-101"));
        String blockerB = start("blocker-b", Specs.maintainerTask("x", "ISSUE-101"));
        await().atMost(Duration.ofMinutes(1)).until(() -> model.requests(blockerA).size() == 1
                && model.requests(blockerB).size() == 1);
        String waiter = start("waited-for-a-slot", Specs.maintainerTask("x", "ISSUE-101"));
        await().atMost(Duration.ofMinutes(1)).until(() -> pendingActivities(waiter).stream()
                .anyMatch(a -> a.getActivityType().getName().equals("AdmissionAcquireSlot") && a.getAttempt() >= 2));
        cancel(blockerA);
        cancel(blockerB);
        await().atMost(Duration.ofMinutes(1)).until(() -> model.requests(waiter).size() == 1);
        cancel(waiter);
        save(waiter);
    }

    private void cancel(String runId) {
        WorkflowStub stub = client.newUntypedWorkflowStub(runId);
        stub.cancel();
        try {
            stub.getResult(RunOutcome.class);
        } catch (WorkflowFailedException expected) {
            // cancelled: outcome saved, slot released
        }
    }

    /** Starts the run with the scenario's workflow id (and task id) in place of the spec's. */
    private String start(String scenario, TaskSpec spec) {
        String runId = workflowId(scenario);
        var withId = new TaskSpec(runId, spec.issueId(), spec.requester(), spec.audience(), spec.scope(),
                spec.limits(), spec.baseRevision(), spec.maintainers(), spec.eval(), spec.suiteBot());
        AgentRunWorkflow run = newRun(runId);
        WorkflowClient.start(run::run, withId);
        return runId;
    }

    private String awaitProposal(String runId, String notThisHash) {
        AgentRunWorkflow run = client.newWorkflowStub(AgentRunWorkflow.class, runId);
        RunView view = await().atMost(Duration.ofMinutes(3)).pollInterval(Duration.ofMillis(200))
                .until(run::view, v -> v.phase() == RunView.Phase.FINISHED
                        || v.phase() == RunView.Phase.AWAITING_APPROVAL && v.pendingProposal() != null
                        && !v.pendingProposal().snapshotHash().equals(notThisHash));
        assertThat(view.phase()).as("ended early: %s", view.outcome()).isEqualTo(RunView.Phase.AWAITING_APPROVAL);
        return view.pendingProposal().snapshotHash();
    }

    private void approve(String runId, String hash) {
        client.newWorkflowStub(AgentRunWorkflow.class, runId).decide(new Decision(hash, Specs.ANA, true, "ok"));
    }

    /** tom (a triager) on ISSUE-101 with these tools and no destination: the run ends with findings. */
    private static TaskSpec triagerTask(ToolName... tools) {
        return new TaskSpec("x", "ISSUE-101", new Requester("tom", Role.TRIAGER), Audience.PRIVATE,
                new ToolScope(EnumSet.copyOf(List.of(tools)), null), Specs.limits(), "r1", Specs.MAINTAINERS, false,
                Specs.SUITE_BOT);
    }

    private static String workflowId(String scenario) {
        return "history." + scenario;
    }

    /** The history as JSON, with each worker's identity (pid@host) replaced: the file is committed. */
    private void save(String workflowId) throws Exception {
        String json = client.fetchHistory(workflowId).toJson(true)
                .replaceAll("\"identity\": \"[^\"]*\"", "\"identity\": \"history-recorder\"");
        Files.writeString(OUT.resolve(workflowId + ".json"), json);
    }

    private static String discount(String from, String to) {
        return "{\"path\":\"src/shop/DiscountPolicy.java\",\"old_text\":\"new BigDecimal(\\\"" + from
                + "\\\")\",\"new_text\":\"new BigDecimal(\\\"" + to + "\\\")\"}";
    }
}
