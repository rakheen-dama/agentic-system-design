package com.agenticsystemdesign.agentsandharnesses.run;

import static com.agenticsystemdesign.agentsandharnesses.support.ScriptedModel.call;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.agenticsystemdesign.agentsandharnesses.contracts.AgentRunWorkflow;
import com.agenticsystemdesign.agentsandharnesses.contracts.Audience;
import com.agenticsystemdesign.agentsandharnesses.contracts.Decision;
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
 * a base that moved (rebase, re-verify, a second approval), and a cancellation while waiting.
 */
@EnabledIfEnvironmentVariable(named = "RECORD_HISTORIES", matches = "true")
class HistoryRecorder extends HarnessTestSupport {

    static final String FOLDER = "histories";
    /** The workflow id of each recorded history; each file is named after its workflow id. */
    static final List<String> WORKFLOW_IDS = List.of("history.investigation", "history.subagent",
            "history.subagent~investigate-1", "history.not-fixed", "history.published-after-a-crash",
            "history.base-moved", "history.cancelled-while-waiting");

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
        http().perform(post("/demo/code-host/merge").param("touch", "unrelated")).andExpect(status().isOk());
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
