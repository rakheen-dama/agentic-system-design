package com.agenticsystemdesign.agentsandharnesses.support;

import com.agenticsystemdesign.agentsandharnesses.contracts.AgentRunWorkflow;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunOutcome;
import com.agenticsystemdesign.agentsandharnesses.contracts.TaskQueues;
import com.agenticsystemdesign.agentsandharnesses.publish.LocalCodeHost;
import com.agenticsystemdesign.agentsandharnesses.temporal.Workers;
import io.temporal.api.enums.v1.EventType;
import io.temporal.api.history.v1.HistoryEvent;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import io.temporal.testing.TestWorkflowEnvironment;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Base class of the core tests: the whole app on the scripted model, Temporal's test server, and a real Postgres.
 * The Spring context (and with it the test server and the container) is shared by every test class that extends
 * this without adding configuration, so give each run a fresh task id ({@link #newTaskId()}).
 */
@SpringBootTest(properties = "agent.model.provider=scripted")
@Import(HarnessTestConfiguration.class)
public abstract class HarnessTestSupport {

    @Autowired protected WorkflowClient client;
    @Autowired protected TestWorkflowEnvironment temporal;
    @Autowired protected Workers workers;
    @Autowired protected ScriptedModel model;
    @Autowired protected JdbcClient jdbc;
    @Autowired protected WebApplicationContext web;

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

    /** The run's result, waiting for it (time skipping runs while the test waits). */
    protected RunOutcome result(String runId) {
        return client.newUntypedWorkflowStub(runId).getResult(RunOutcome.class);
    }

    @BeforeEach
    void freshModel() {
        model.reset();
        if (!workers.isRunning()) {
            workers.start(); // a test that killed them must not leave the next one without workers
        }
    }

    /**
     * Every test starts from the seeded shop: a fix another test published (or a teammate's merge) must not be the
     * next test's base. Revisions are immutable and kept; only the branch pointer goes back.
     */
    @BeforeEach
    protected void freshCodeHost() {
        jdbc.sql("update branches set head = :first where name = :branch")
                .param("first", LocalCodeHost.FIRST_REVISION)
                .param("branch", "shop/fixes") // agent.approval.destination
                .update();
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
}
