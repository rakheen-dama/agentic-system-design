package com.agenticsystemdesign.agentsandharnesses;

import com.agenticsystemdesign.agentsandharnesses.agent.AgentLoop;
import com.agenticsystemdesign.agentsandharnesses.approval.ApprovalGate;
import com.agenticsystemdesign.agentsandharnesses.gateway.Message;
import com.agenticsystemdesign.agentsandharnesses.gateway.ModelAdapter;
import com.agenticsystemdesign.agentsandharnesses.gateway.ModelRequest;
import com.agenticsystemdesign.agentsandharnesses.gateway.ScriptedModel;
import com.agenticsystemdesign.agentsandharnesses.task.Findings;
import com.agenticsystemdesign.agentsandharnesses.task.RunLog;
import com.agenticsystemdesign.agentsandharnesses.task.Task;
import com.agenticsystemdesign.agentsandharnesses.task.TaskIntake;
import com.agenticsystemdesign.agentsandharnesses.task.TaskStore;
import com.agenticsystemdesign.agentsandharnesses.task.Workspaces;
import com.agenticsystemdesign.agentsandharnesses.trace.Trace;
import com.agenticsystemdesign.agentsandharnesses.worker.WorkerPool;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Shared setup: the scripted model, a real Postgres (Testcontainers), the real Docker sandbox, workers off (each
 * test drives worker-a or worker-b itself). Faults and the script are cleared before every test.
 */
@SpringBootTest(properties = {"agent.model.provider=scripted", "agent.workers.enabled=false",
        "agent.workspace.root=build/test-runs"})
@Import(TestcontainersConfiguration.class)
public abstract class HarnessSmokeTest {

    @Autowired protected ModelAdapter adapter;
    @Autowired protected TaskIntake intake;
    @Autowired protected TaskStore tasks;
    @Autowired protected RunLog runLog;
    @Autowired protected Findings findings;
    @Autowired protected Trace trace;
    @Autowired protected WorkerPool pool;
    @Autowired protected ApprovalGate approvals;
    @Autowired protected Workspaces workspaces;
    @Autowired protected Faults faults;
    @Autowired protected JdbcClient db;

    protected ScriptedModel model;

    @BeforeEach
    void cleanSlate() {
        model = (ScriptedModel) adapter;
        model.reset();
        faults.reset();
    }

    protected String newTask(String issue, String requester) {
        return intake.create(issue, requester, null).id();
    }

    protected String newTask(String issue, String requester, TaskIntake.Limits limits) {
        return intake.create(issue, requester, limits).id();
    }

    protected AgentLoop.Outcome run(String taskId) {
        return run(taskId, "worker-a");
    }

    protected AgentLoop.Outcome run(String taskId, String worker) {
        Optional<AgentLoop.Outcome> outcome = pool.worker(worker).runTask(taskId);
        return outcome.orElseThrow(() -> new AssertionError(taskId + " was not claimable"));
    }

    protected Task task(String id) {
        return tasks.get(id);
    }

    protected Path workspace(String id) {
        return workspaces.dirs(id).workspace();
    }

    /** JSON written with single quotes, for readable scripts: j("{'path':'src/x'}"). */
    protected static String j(String singleQuoted) {
        return singleQuoted.replace('\'', '"');
    }

    /** The tool results (by tool name) a request carried. */
    protected static List<String> toolResults(ModelRequest request, String tool) {
        return request.messages().stream().filter(m -> m.role() == Message.Role.TOOL && tool.equals(m.toolName()))
                .map(Message::content).toList();
    }

    protected static String text(ModelRequest request) {
        return String.join("\n", request.messages().stream().map(Message::content).toList());
    }

    protected List<String> traceNames(String taskId, String kind) {
        return trace.events(taskId).stream().filter(e -> e.kind().equals(kind)).map(Trace.Event::name).toList();
    }

    protected List<Trace.Event> traceOutcome(String taskId, String outcome) {
        return trace.events(taskId).stream().filter(e -> e.outcome().equals(outcome)).toList();
    }

    // ---- The scripted fix for ISSUE-101 (discount): six turns, parallel reads in the second. ----

    protected static final String FIX_OLD = "return PERCENT_OFF.getOrDefault(code, BigDecimal.ZERO);";
    protected static final String FIX_NEW = "return PERCENT_OFF.getOrDefault(code, BigDecimal.ZERO).movePointLeft(2);";

    protected void scriptDiscountInvestigation() {
        model.enqueueCalls("run_tests", j("{'name_prefix':'checkout.discount'}"));
        model.enqueueCalls("read_file", j("{'path':'src/shop/Checkout.java'}"),
                "read_file", j("{'path':'src/shop/DiscountPolicy.java'}"));
        model.enqueueCalls("note_finding", j("{'finding':'DiscountPolicy.rateFor returns 10 for SAVE10, but "
                + "Checkout multiplies by (1 - rate), so it expects 0.10'}"));
    }

    protected void scriptDiscountFix() {
        model.enqueueCalls("edit_file", "{\"path\":\"src/shop/DiscountPolicy.java\",\"old_text\":\"" + FIX_OLD
                + "\",\"new_text\":\"" + FIX_NEW + "\"}");
        model.enqueueCalls("run_tests", j("{'name_prefix':'checkout.discount'}"));
    }

    protected void scriptFinish(String status) {
        model.enqueueCalls("finish_task", j("{'status':'" + status + "','answer':'SAVE10 was applied as 10 instead "
                + "of 0.10; rateFor now returns a fraction','evidence':'checkout.discount_save10 passes'}"));
    }
}
