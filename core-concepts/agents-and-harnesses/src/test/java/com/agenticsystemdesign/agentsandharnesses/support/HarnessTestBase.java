package com.agenticsystemdesign.agentsandharnesses.support;

import com.agenticsystemdesign.agentsandharnesses.contracts.AgentRunWorkflow;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunOutcome;
import com.agenticsystemdesign.agentsandharnesses.contracts.TaskQueues;
import com.agenticsystemdesign.agentsandharnesses.contracts.TaskSpec;
import com.agenticsystemdesign.agentsandharnesses.publish.LocalCodeHost;
import com.agenticsystemdesign.agentsandharnesses.temporal.Workers;
import io.temporal.api.common.v1.WorkflowExecution;
import io.temporal.api.enums.v1.EventType;
import io.temporal.api.history.v1.HistoryEvent;
import io.temporal.api.workflow.v1.PendingActivityInfo;
import io.temporal.api.workflowservice.v1.DescribeWorkflowExecutionRequest;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * What the app-level tests share, whichever Temporal they run on ({@link HarnessTestSupport}: the in-memory test
 * server; {@link DevServerTestSupport}: the dev server in a container). The Spring context is shared by every test
 * class on the same support class, so give each run a fresh task id ({@link #newTaskId()}).
 */
public abstract class HarnessTestBase {

    @Autowired protected WorkflowClient client;
    @Autowired protected Workers workers;
    @Autowired protected ScriptedModel model;
    @Autowired protected JdbcClient jdbc;
    @Autowired protected WebApplicationContext web;
    @Autowired protected PublishCrash publishCrash;
    @Autowired protected SandboxOutage sandboxOutage;

    /** The app's HTTP endpoints, in process. */
    protected MockMvc http() {
        return MockMvcBuilders.webAppContextSetup(web).build();
    }

    /** The events of a run's history, in order. */
    protected List<HistoryEvent> history(String workflowId) {
        return client.fetchHistory(workflowId).getHistory().getEventsList();
    }

    protected List<HistoryEvent> events(String workflowId, EventType type) {
        return history(workflowId).stream().filter(e -> e.getEventType() == type).toList();
    }

    /** Activity types scheduled, in order (ModelNextTurn, ToolRun, ...). */
    protected List<String> scheduledActivities(String workflowId) {
        return events(workflowId, EventType.EVENT_TYPE_ACTIVITY_TASK_SCHEDULED).stream()
                .map(e -> e.getActivityTaskScheduledEventAttributes().getActivityType().getName()).toList();
    }

    /** Durable timers started and not yet fired or cancelled. */
    protected long openTimers(String workflowId) {
        return events(workflowId, EventType.EVENT_TYPE_TIMER_STARTED).size()
                - events(workflowId, EventType.EVENT_TYPE_TIMER_FIRED).size()
                - events(workflowId, EventType.EVENT_TYPE_TIMER_CANCELED).size();
    }

    /**
     * For each activity of this type, in schedule order, the attempt that ended it (the history records only the
     * last attempt's start), or 0 for one still running.
     */
    protected List<Integer> attempts(String workflowId, String activityType) {
        List<HistoryEvent> history = history(workflowId);
        return history.stream()
                .filter(e -> e.getEventType() == EventType.EVENT_TYPE_ACTIVITY_TASK_SCHEDULED
                        && e.getActivityTaskScheduledEventAttributes().getActivityType().getName().equals(activityType))
                .map(scheduled -> history.stream()
                        .filter(e -> e.getEventType() == EventType.EVENT_TYPE_ACTIVITY_TASK_STARTED
                                && e.getActivityTaskStartedEventAttributes().getScheduledEventId()
                                == scheduled.getEventId())
                        .map(e -> e.getActivityTaskStartedEventAttributes().getAttempt())
                        .findFirst().orElse(0))
                .toList();
    }

    /** The activities running or waiting to be retried, as the server sees them now. */
    protected List<PendingActivityInfo> pendingActivities(String workflowId) {
        return client.getWorkflowServiceStubs().blockingStub().describeWorkflowExecution(
                        DescribeWorkflowExecutionRequest.newBuilder()
                                .setNamespace(client.getOptions().getNamespace())
                                .setExecution(WorkflowExecution.newBuilder().setWorkflowId(workflowId))
                                .build())
                .getPendingActivitiesList();
    }

    /**
     * The run's result, waiting for it (on the in-memory server, time skipping runs while the test waits). A run that
     * never ends fails the test after 3 minutes rather than hanging the build.
     */
    protected RunOutcome result(String runId) {
        try {
            return client.newUntypedWorkflowStub(runId).getResult(3, TimeUnit.MINUTES, RunOutcome.class);
        } catch (TimeoutException e) {
            throw new AssertionError("run " + runId + " did not end within 3 minutes", e);
        }
    }

    @BeforeEach
    void freshModelAndShop() {
        model.reset();
        if (!workers.isRunning()) {
            workers.start(); // a test that killed them must not leave the next one without workers
        }
        resetShop();
        // ...and with nothing left over from a test that failed half-way: no slot held, no crash armed, sandbox up.
        jdbc.sql("delete from run_slots").update();
        publishCrash.disarm();
        sandboxOutage.up();
    }

    /**
     * Every test starts from the same shop: a fix published by an earlier test (or a teammate's merge) is not on the
     * branch. Revisions are immutable and kept; only the branch pointer goes back.
     */
    protected void resetShop() {
        jdbc.sql("update branches set head = :first where name = :branch")
                .param("first", LocalCodeHost.FIRST_REVISION).param("branch", Specs.DESTINATION).update();
    }

    /** A fresh task id (also a valid Idempotency-Key: no '-'). */
    protected static String newTaskId() {
        return "task" + UUID.randomUUID().toString().substring(0, 8);
    }

    /** A stub for a new run on the agent-runs queue; the workflow id is the task id. */
    protected AgentRunWorkflow newRun(String taskId) {
        return client.newWorkflowStub(AgentRunWorkflow.class, WorkflowOptions.newBuilder()
                .setTaskQueue(TaskQueues.AGENT_RUNS)
                .setWorkflowId(taskId)
                .build());
    }

    /** Starts a run of {@code spec} (workflow id = its task id) without waiting for it. */
    protected AgentRunWorkflow start(TaskSpec spec) {
        AgentRunWorkflow run = newRun(spec.taskId());
        WorkflowClient.start(run::run, spec);
        return run;
    }
}
