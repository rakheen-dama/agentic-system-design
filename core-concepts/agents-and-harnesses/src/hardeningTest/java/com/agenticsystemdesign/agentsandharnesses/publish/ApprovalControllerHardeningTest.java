package com.agenticsystemdesign.agentsandharnesses.publish;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.contracts.AgentRunWorkflow;
import com.agenticsystemdesign.agentsandharnesses.contracts.Decision;
import com.agenticsystemdesign.agentsandharnesses.contracts.Findings;
import com.agenticsystemdesign.agentsandharnesses.contracts.Proposal;
import com.agenticsystemdesign.agentsandharnesses.contracts.Requester;
import com.agenticsystemdesign.agentsandharnesses.contracts.Role;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunOutcome;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunView;
import com.agenticsystemdesign.agentsandharnesses.contracts.TaskQueues;
import com.agenticsystemdesign.agentsandharnesses.contracts.TaskSpec;
import com.agenticsystemdesign.agentsandharnesses.web.Identity;
import com.agenticsystemdesign.agentsandharnesses.web.RunAccess;
import io.temporal.api.history.v1.HistoryEvent;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import io.temporal.testing.TestWorkflowEnvironment;
import io.temporal.workflow.Workflow;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * Hardening, not the lesson: the controller half of H3. The decision travels as an Update; the run's validator (here
 * a stand-in that waits on one hash) is what refuses it, and a refused Update leaves nothing in the run's history.
 */
class ApprovalControllerHardeningTest {

    static final String PENDING_HASH = "a1b2c3d4e5f6";

    /** Stand-in for the run: waits for a maintainer's decision on {@link #PENDING_HASH}. */
    public static class WaitingRun implements AgentRunWorkflow {

        private Decision decision;

        @Override
        public RunOutcome run(TaskSpec spec) {
            Workflow.await(() -> decision != null);
            return new RunOutcome(decision.approved() ? RunOutcome.Status.DONE : RunOutcome.Status.REJECTED, "",
                    new Findings(List.of(), "", null, 0, 0), 0, 0, 0);
        }

        @Override
        public String decide(Decision decision) {
            this.decision = decision;
            return decision.approved() ? "publishing" : "rejected";
        }

        @Override
        public void validateDecide(Decision decision) {
            if (this.decision != null) {
                throw new IllegalStateException("no proposal is pending");
            }
            if (!PENDING_HASH.equals(decision.snapshotHash())) {
                throw new IllegalArgumentException("not the pending proposal: the run waits on " + PENDING_HASH);
            }
            if (decision.decidedBy().role() != Role.MAINTAINER) {
                throw new IllegalArgumentException(decision.decidedBy().name() + " is not a maintainer");
            }
        }

        @Override
        public RunView view() {
            return null;
        }
    }

    /** The same, but it stays open after the decision (as a run does while it publishes). */
    public static class StillPublishingRun extends WaitingRun {

        @Override
        public RunOutcome run(TaskSpec spec) {
            super.run(spec);
            Workflow.sleep(java.time.Duration.ofDays(1));
            return null;
        }
    }

    private static final String STAYS_OPEN = "approval-stays-open";

    private PublishParts parts;
    private TestWorkflowEnvironment temporal;
    private WorkflowClient client;
    private MockMvc http;

    @BeforeEach
    void setUp() {
        parts = PublishParts.fresh();
        temporal = TestWorkflowEnvironment.newInstance();
        temporal.newWorker(TaskQueues.AGENT_RUNS).registerWorkflowImplementationTypes(WaitingRun.class);
        temporal.newWorker(STAYS_OPEN).registerWorkflowImplementationTypes(StillPublishingRun.class);
        temporal.start();
        client = temporal.getWorkflowClient();
        http = MockMvcBuilders.standaloneSetup(
                new ApprovalController(parts.proposals, new Identity(parts.properties),
                        new RunAccess(new Identity(parts.properties)), client)).build();
    }

    @AfterEach
    void tearDown() {
        temporal.close();
    }

    @Test
    void anApprovalFromANonMaintainerOrForAnotherHashLeavesNoTrace() throws Exception {
        String runId = "task-h3";
        var run = client.newWorkflowStub(AgentRunWorkflow.class, WorkflowOptions.newBuilder()
                .setTaskQueue(TaskQueues.AGENT_RUNS).setWorkflowId(runId).build());
        WorkflowClient.start(run::run, (TaskSpec) null);

        decide(runId, null, PENDING_HASH).andExpect(status().isForbidden());
        decide(runId, "mallory", PENDING_HASH).andExpect(status().isForbidden());
        decide(runId, "tom", PENDING_HASH).andExpect(status().isForbidden())   // the live config: a triager
                .andExpect(jsonPath("$.detail").value("tom is not a maintainer"));
        decide(runId, "ana", "ffff0000").andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("not the pending proposal: the run waits on " + PENDING_HASH));
        assertThat(updateEvents(runId)).isEmpty();

        decide(runId, "ana", PENDING_HASH).andExpect(status().isOk()).andExpect(jsonPath("$.next").value("publishing"));

        assertThat(updateEvents(runId)).isNotEmpty();
        assertThat(client.newUntypedWorkflowStub(runId).getResult(RunOutcome.class).status())
                .isEqualTo(RunOutcome.Status.DONE);
        decide("no-such-run", "ana", PENDING_HASH).andExpect(status().isNotFound());
        // The run has finished: a new decision finds no open run; the same one, retried, gets its first answer.
        decide(runId, "ana", PENDING_HASH, false).andExpect(status().isNotFound());
        decide(runId, "ana", PENDING_HASH).andExpect(status().isOk()).andExpect(jsonPath("$.next").value("publishing"));
    }

    @Test
    void aMaintainerRemovedFromConfigAfterIntakeCanNoLongerApprove() throws Exception {
        String runId = "task-revoked";
        var run = client.newWorkflowStub(AgentRunWorkflow.class, WorkflowOptions.newBuilder()
                .setTaskQueue(TaskQueues.AGENT_RUNS).setWorkflowId(runId).build());
        WorkflowClient.start(run::run, (TaskSpec) null); // the run froze ana as a maintainer at intake

        // Config changed since: ana is a triager now. The edge reads the live config, so her approval stops there.
        var p = parts.properties;
        var now = new AgentProperties(p.temporal(), p.model(), p.ollama(), p.anthropic(), p.budgetUsd(),
                p.connectTimeout(), p.responseTimeout(), p.retry(), p.pricing(), p.limits(), p.context(), p.tools(),
                p.sandbox(), p.workspace(), p.admission(), p.approval(),
                new AgentProperties.People(List.of("bea"), List.of("ana", "tom"), p.people().suiteBot()),
                p.subagent(), p.evals());
        MockMvc revoked = MockMvcBuilders.standaloneSetup(new ApprovalController(parts.proposals, new Identity(now),
                new RunAccess(new Identity(now)), client)).build();

        revoked.perform(post("/runs/{id}/decision", runId).header(Identity.HEADER, "ana")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"snapshotHash\":\"" + PENDING_HASH + "\",\"approved\":true}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.detail").value("ana is not a maintainer"));
        assertThat(updateEvents(runId)).isEmpty();
    }

    @Test
    void aRetriedApprovalGetsTheFirstOnesAnswerNotAConflict() throws Exception {
        String runId = "task-retried";
        var run = client.newWorkflowStub(AgentRunWorkflow.class, WorkflowOptions.newBuilder()
                .setTaskQueue(STAYS_OPEN).setWorkflowId(runId).build());
        WorkflowClient.start(run::run, (TaskSpec) null);

        decide(runId, "ana", PENDING_HASH).andExpect(status().isOk()).andExpect(jsonPath("$.next").value("publishing"));
        // The response was lost and the client sends it again: the same Update (hash, decider, answer), so Temporal
        // hands back its result, and the run took one decision.
        decide(runId, "ana", PENDING_HASH).andExpect(status().isOk()).andExpect(jsonPath("$.next").value("publishing"));
        assertThat(updateEvents(runId)).filteredOn(name -> name.endsWith("UPDATE_ACCEPTED")).hasSize(1);
    }

    @Test
    void aMaintainerReadsTheHashBaseDiffAndVerdictTheyAreAskedToApprove() throws Exception {
        Proposal proposal = parts.propose("run-1", parts.edit("run-1", "r1", "src/shop/DiscountPolicy.java",
                "new BigDecimal(\"10\")", "new BigDecimal(\"0.10\")"));

        http.perform(get("/runs/run-1/proposal").header(Identity.HEADER, "ana")).andExpect(status().isOk())
                .andExpect(jsonPath("$.snapshotHash").value(proposal.snapshotHash()))
                .andExpect(jsonPath("$.baseRevision").value("r1"))
                .andExpect(jsonPath("$.destination").value(PublishParts.DESTINATION))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.verdict.kind").value("VERIFIED"))
                .andExpect(jsonPath("$.diff").value(containsString("+++ b/src/shop/DiscountPolicy.java")));
        http.perform(get("/runs/run-9/proposal").header(Identity.HEADER, "ana")).andExpect(status().isNotFound());
        // Nobody unnamed, and nobody who is neither the run's requester nor a maintainer, reads it.
        http.perform(get("/runs/run-1/proposal")).andExpect(status().isForbidden());
        http.perform(get("/runs/run-1/proposal").header(Identity.HEADER, "tom")).andExpect(status().isForbidden());

        // Once rejected, it shows who rejected it and why, not PENDING; a retried record changes nothing.
        var rejection = new Decision(proposal.snapshotHash(), new Requester("ana", Role.MAINTAINER), false,
                "clamps instead of fixing");
        parts.changes.recordDecision(proposal, rejection);
        parts.changes.recordDecision(proposal, rejection);
        http.perform(get("/runs/run-1/proposal").header(Identity.HEADER, "ana")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.decidedBy").value("ana"))
                .andExpect(jsonPath("$.comment").value("clamps instead of fixing"));
    }

    private ResultActions decide(String runId, String user, String hash) throws Exception {
        return decide(runId, user, hash, true);
    }

    private ResultActions decide(String runId, String user, String hash, boolean approved) throws Exception {
        var request = post("/runs/{id}/decision", runId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"snapshotHash\":\"" + hash + "\",\"approved\":" + approved
                        + ",\"comment\":\"looks right\"}");
        if (user != null) {
            request.header(Identity.HEADER, user);
        }
        return http.perform(request);
    }

    private List<String> updateEvents(String runId) {
        return client.fetchHistory(runId).getHistory().getEventsList().stream()
                .map(HistoryEvent::getEventType).map(Enum::name).filter(name -> name.contains("UPDATE")).toList();
    }
}
