package com.agenticsystemdesign.agentsandharnesses.support;

import com.agenticsystemdesign.agentsandharnesses.contracts.AgentRunWorkflow;
import com.agenticsystemdesign.agentsandharnesses.contracts.Audience;
import com.agenticsystemdesign.agentsandharnesses.contracts.Limits;
import com.agenticsystemdesign.agentsandharnesses.contracts.Requester;
import com.agenticsystemdesign.agentsandharnesses.contracts.Role;
import com.agenticsystemdesign.agentsandharnesses.contracts.TaskQueues;
import com.agenticsystemdesign.agentsandharnesses.contracts.TaskSpec;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolName;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolScope;
import com.agenticsystemdesign.agentsandharnesses.temporal.Workers;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import io.temporal.testing.TestWorkflowEnvironment;
import java.util.EnumSet;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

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

    @BeforeEach
    void freshModel() {
        model.reset();
        if (!workers.isRunning()) {
            workers.start(); // a test that killed them must not leave the next one without workers
        }
    }

    protected static String newTaskId() {
        return "task-" + UUID.randomUUID().toString().substring(0, 8);
    }

    /** A stub for a new run on the agent-runs queue; the workflow id is the task id. */
    protected AgentRunWorkflow newRun(String taskId) {
        return client.newWorkflowStub(AgentRunWorkflow.class, WorkflowOptions.newBuilder()
                .setTaskQueue(TaskQueues.AGENT_RUNS)
                .setWorkflowId(taskId)
                .build());
    }

    /** ana (a maintainer) on a private issue, with the plan's default limits and every tool a maintainer gets. */
    protected static TaskSpec maintainerTask(String taskId, String issueId) {
        return new TaskSpec(taskId, issueId, new Requester("ana", Role.MAINTAINER), Audience.PRIVATE,
                new ToolScope(EnumSet.allOf(ToolName.class), "shop/fixes"), defaultLimits(), "r1", false);
    }

    protected static Limits defaultLimits() {
        return new Limits(20, 180, 240, 0.50, 3, 5, 3, 1024);
    }
}
