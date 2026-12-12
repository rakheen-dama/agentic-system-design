package com.agenticsystemdesign.agentsandharnesses.web;

import com.agenticsystemdesign.agentsandharnesses.approval.Approval;
import com.agenticsystemdesign.agentsandharnesses.approval.ApprovalGate;
import com.agenticsystemdesign.agentsandharnesses.context.ContextBuilder;
import com.agenticsystemdesign.agentsandharnesses.gateway.Message;
import com.agenticsystemdesign.agentsandharnesses.task.Findings;
import com.agenticsystemdesign.agentsandharnesses.task.Issue;
import com.agenticsystemdesign.agentsandharnesses.task.Issues;
import com.agenticsystemdesign.agentsandharnesses.task.RunLog;
import com.agenticsystemdesign.agentsandharnesses.task.Task;
import com.agenticsystemdesign.agentsandharnesses.task.TaskIntake;
import com.agenticsystemdesign.agentsandharnesses.task.TaskStore;
import com.agenticsystemdesign.agentsandharnesses.task.Workspaces;
import com.agenticsystemdesign.agentsandharnesses.tools.Tools;
import com.agenticsystemdesign.agentsandharnesses.trace.Trace;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Start a task, watch it, see what the model saw and what happened, and answer its approval requests. */
@RestController
public class TaskController {

    private final TaskIntake intake;
    private final TaskStore tasks;
    private final Issues issues;
    private final RunLog runLog;
    private final Findings findings;
    private final ApprovalGate approvals;
    private final Trace trace;
    private final ContextBuilder context;
    private final Tools tools;
    private final Workspaces workspaces;

    public TaskController(TaskIntake intake, TaskStore tasks, Issues issues, RunLog runLog, Findings findings,
                          ApprovalGate approvals, Trace trace, ContextBuilder context, Tools tools,
                          Workspaces workspaces) {
        this.intake = intake;
        this.tasks = tasks;
        this.issues = issues;
        this.runLog = runLog;
        this.findings = findings;
        this.approvals = approvals;
        this.trace = trace;
        this.context = context;
        this.tools = tools;
        this.workspaces = workspaces;
    }

    public record NewTask(String issue, String requester, TaskIntake.Limits limits) { }

    @PostMapping("/tasks")
    public ResponseEntity<TaskIntake.Created> create(@RequestBody NewTask body) {
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(intake.create(body.issue(), body.requester(),
                body.limits()));
    }

    @GetMapping("/issues")
    public List<Issue> issues() {
        return issues.all();
    }

    @GetMapping("/tasks")
    public List<Map<String, Object>> recent() {
        return tasks.recent(20).stream().map(t -> Map.<String, Object>of("id", t.id(), "issue", t.issueId(),
                "status", t.status(), "verification", String.valueOf(t.verification()), "turns", t.turns())).toList();
    }

    public record TaskView(Task task, List<String> findings, Approval pendingApproval, List<String> published,
                           Trace.Summary trace) { }

    @GetMapping("/tasks/{id}")
    public TaskView get(@PathVariable String id) {
        return new TaskView(tasks.get(id), findings.of(id), approvals.pending(id).orElse(null),
                approvals.published(id), trace.summary(id));
    }

    /** Everything saved: the conversation a replacement worker rebuilds from. */
    @GetMapping("/tasks/{id}/messages")
    public List<RunLog.Logged> messages(@PathVariable String id) {
        return runLog.load(id);
    }

    /** What the model would see on its next call (the working context), without changing anything. */
    @GetMapping("/tasks/{id}/context")
    public Map<String, Object> context(@PathVariable String id) {
        Task t = tasks.get(id);
        var definitions = Tools.definitions(tools.inScope(t.tools()));
        var log = runLog.load(id);
        var view = context.assemble(t.compactedThrough(), t.progressNote(), log, definitions);
        return Map.of("savedMessages", log.size(), "promptMessages", view.messages().size(),
                "estimatedTokens", view.estimatedTokens(), "compactedThrough", t.compactedThrough(),
                "tools", t.tools(), "messages", view.messages().stream().map(TaskController::brief).toList());
    }

    @GetMapping("/tasks/{id}/trace")
    public Map<String, Object> trace(@PathVariable String id) {
        return Map.of("summary", trace.summary(id), "events", trace.events(id));
    }

    @GetMapping("/tasks/{id}/approvals")
    public List<Approval> approvals(@PathVariable String id) {
        return approvals.all(id);
    }

    @GetMapping("/tasks/{id}/diff")
    public String diff(@PathVariable String id) {
        tasks.get(id);
        return workspaces.diff(id);
    }

    public record Decision(String decision, String fingerprint, String by, String note) { }

    @PostMapping("/tasks/{id}/approval")
    public ResponseEntity<Object> decide(@PathVariable String id, @RequestBody Decision body) {
        var result = approvals.decide(id, "approve".equalsIgnoreCase(body.decision()), body.fingerprint(), body.by(),
                body.note());
        return switch (result) {
            case ApprovalGate.Decision.Accepted a -> ResponseEntity.ok(a.approval());
            case ApprovalGate.Decision.Refused r -> ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("refused", r.reason()));
        };
    }

    private static String brief(Message m) {
        String calls = m.toolCalls().isEmpty() ? "" : " calls " + m.toolCalls().stream()
                .map(c -> c.name() + c.rawArguments()).toList();
        String text = m.content().length() > 300 ? m.content().substring(0, 300) + "..." : m.content();
        return m.role() + (m.toolName() == null ? "" : "(" + m.toolName() + ")") + ": " + text + calls;
    }
}
