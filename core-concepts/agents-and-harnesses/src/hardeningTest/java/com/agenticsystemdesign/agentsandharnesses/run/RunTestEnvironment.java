package com.agenticsystemdesign.agentsandharnesses.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.agenticsystemdesign.agentsandharnesses.contracts.AdmissionActivities;
import com.agenticsystemdesign.agentsandharnesses.contracts.AgentRunWorkflow;
import com.agenticsystemdesign.agentsandharnesses.contracts.Audience;
import com.agenticsystemdesign.agentsandharnesses.contracts.Limits;
import com.agenticsystemdesign.agentsandharnesses.contracts.Requester;
import com.agenticsystemdesign.agentsandharnesses.contracts.Role;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunOutcome;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunView;
import com.agenticsystemdesign.agentsandharnesses.contracts.TaskQueues;
import com.agenticsystemdesign.agentsandharnesses.contracts.TaskSpec;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolName;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolScope;
import io.temporal.api.enums.v1.EventType;
import io.temporal.api.history.v1.HistoryEvent;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import io.temporal.client.WorkflowStub;
import io.temporal.testing.TestWorkflowEnvironment;
import io.temporal.testing.WorkflowReplayer;
import com.agenticsystemdesign.agentsandharnesses.support.Specs;
import java.time.Duration;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Predicate;

/**
 * Temporal's in-memory test server (time skipping) with the run's real workflows on it and {@link RunFakes} behind
 * every activity. One per test.
 */
final class RunTestEnvironment implements AutoCloseable {

    final TestWorkflowEnvironment temporal = TestWorkflowEnvironment.newInstance();
    final WorkflowClient client = temporal.getWorkflowClient();
    final RunFakes.Model model = new RunFakes.Model();
    final RunFakes.Tools tools = new RunFakes.Tools();
    final RunFakes.Changes changes = new RunFakes.Changes();
    final RunFakes.Verifier verifier = new RunFakes.Verifier();
    final RunFakes.Records records = new RunFakes.Records();
    final RunFakes.Admission fakeAdmission = new RunFakes.Admission();

    RunTestEnvironment() {
        this(null);
    }

    /** @param admission a real admission (Postgres), or null for the in-memory fake */
    RunTestEnvironment(AdmissionActivities admission) {
        var runs = temporal.newWorker(TaskQueues.AGENT_RUNS);
        new RunWorkflows().registerOn(runs);
        runs.registerActivitiesImplementations(tools, changes, records,
                admission != null ? admission : fakeAdmission);
        temporal.newWorker(TaskQueues.MODEL_CALLS).registerActivitiesImplementations(model);
        temporal.newWorker(TaskQueues.VERIFICATION).registerActivitiesImplementations(verifier);
        temporal.start();
    }

    // ── Specs.

    static final Requester ANA = new Requester("ana", Role.MAINTAINER);
    static final Requester TOM = new Requester("tom", Role.TRIAGER);
    static final Requester SUITE_BOT = new Requester("suite-bot", Role.TRIAGER);
    /** Who may approve, frozen into every spec: config's {@code agent.people.maintainers}. */
    static final List<String> MAINTAINERS = List.of("ana");

    /** The plan's defaults ({@link Specs#limits()}): 20 turns, 3 / 4 minutes, $0.50, nudge 3, stop 5, repair 3. */
    static Limits limits() {
        return Specs.limits();
    }

    /** ana fixing a private issue: every tool, may propose to shop/fixes. */
    static TaskSpec fix(String taskId) {
        return new TaskSpec(taskId, "ISSUE-101", ANA, Audience.PRIVATE,
                new ToolScope(EnumSet.allOf(ToolName.class), "shop/fixes"), limits(), "r1", MAINTAINERS, false,
                "suite-bot");
    }

    /** A run that may not propose: these tools, no destination. */
    static TaskSpec investigation(String taskId, Limits limits, ToolName... tools) {
        return new TaskSpec(taskId, "ISSUE-101", TOM, Audience.PUBLIC,
                new ToolScope(EnumSet.copyOf(List.of(tools)), null), limits, "r1", MAINTAINERS, false, "suite-bot");
    }

    /** {@code limits} with another parallel-read cap and findings size. */
    static Limits with(Limits limits, int maxParallelTools, int findingsMaxChars) {
        return new Limits(limits.maxTurns(), limits.softDeadlineSeconds(), limits.hardDeadlineSeconds(),
                limits.budgetUsd(), limits.repeatNudgeAt(), limits.repeatStopAt(), limits.repairLimit(),
                limits.replyTokens(), maxParallelTools, limits.approvalTimeoutSeconds(),
                new Limits.Subagent(limits.subagent().maxTurns(), limits.subagent().budgetShare(), findingsMaxChars));
    }

    // ── Running.

    AgentRunWorkflow start(TaskSpec spec) {
        AgentRunWorkflow run = client.newWorkflowStub(AgentRunWorkflow.class, WorkflowOptions.newBuilder()
                .setTaskQueue(TaskQueues.AGENT_RUNS)
                .setWorkflowId(spec.taskId())
                .setWorkflowExecutionTimeout(RunLimits.executionTimeout(spec.limits())) // as intake sets it
                .build());
        WorkflowClient.start(run::run, spec);
        return run;
    }

    /** Waits (real time, no time skipping) until the run's view matches; fails at once if the run ends first. */
    RunView awaitView(AgentRunWorkflow run, Predicate<RunView> condition) {
        RunView[] last = new RunView[1];
        await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(50)).until(() -> {
            last[0] = run.view();
            return condition.test(last[0]) || last[0].phase() == RunView.Phase.FINISHED;
        });
        assertThat(condition).as("the run ended first: %s", last[0]).accepts(last[0]);
        return last[0];
    }

    /**
     * Blocks until the run ends. Time skipping is on while it waits: timers in the way fire at once. A run that never
     * ends fails the test after 3 minutes rather than hanging the build (as {@code HarnessTestBase.result} does).
     */
    static RunOutcome result(AgentRunWorkflow run) {
        WorkflowStub stub = WorkflowStub.fromTyped(run);
        try {
            return stub.getResult(3, TimeUnit.MINUTES, RunOutcome.class);
        } catch (TimeoutException e) {
            throw new AssertionError("run " + stub.getExecution().getWorkflowId() + " did not end within 3 minutes", e);
        }
    }

    List<HistoryEvent> history(String workflowId) {
        return client.fetchHistory(workflowId).getHistory().getEventsList();
    }

    List<HistoryEvent> events(String workflowId, EventType type) {
        return history(workflowId).stream().filter(e -> e.getEventType() == type).toList();
    }

    /** Activity types scheduled, in order (ModelNextTurn, ToolRun, ...). */
    List<String> scheduledActivities(String workflowId) {
        return events(workflowId, EventType.EVENT_TYPE_ACTIVITY_TASK_SCHEDULED).stream()
                .map(e -> e.getActivityTaskScheduledEventAttributes().getActivityType().getName()).toList();
    }

    /** The recorded history replays on the current workflow code without a non-determinism error. */
    void assertReplays(String workflowId) {
        try {
            WorkflowReplayer.replayWorkflowExecution(client.fetchHistory(workflowId), AgentRunWorkflowImpl.class,
                    InvestigateWorkflowImpl.class);
        } catch (Exception e) {
            throw new AssertionError("history of " + workflowId + " does not replay", e);
        }
    }

    @Override
    public void close() {
        temporal.close();
    }
}
