package com.agenticsystemdesign.agentsandharnesses.task;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.tools.ToolScope;
import java.time.Duration;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Turns "run the agent on this issue, for this requester" into a queued task: a fresh workspace, the tool scope
 * (decided here, once), and the limits. A request may lower the limits for itself, never raise them.
 */
@Component
public class TaskIntake {

    private final TaskStore tasks;
    private final Issues issues;
    private final Workspaces workspaces;
    private final AgentProperties props;

    public TaskIntake(TaskStore tasks, Issues issues, Workspaces workspaces, AgentProperties props) {
        this.tasks = tasks;
        this.issues = issues;
        this.workspaces = workspaces;
        this.props = props;
    }

    /** Optional lower limits for one task (the demo's runaway episode). */
    public record Limits(Integer maxTurns, Integer softDeadlineSeconds, Integer hardDeadlineSeconds,
                         Double budgetUsd) {

        public static final Limits DEFAULTS = new Limits(null, null, null, null);
    }

    public record Created(String id, ToolScope.Decision scope) { }

    public Created create(String issueId, String requester, Limits limits) {
        Issue issue = issues.get(issueId);
        ToolScope.Decision scope = ToolScope.forTask(requester, issue.audience(), props.maintainers());
        String id = "T-" + UUID.randomUUID().toString().substring(0, 8);
        workspaces.create(id);
        var l = props.limits();
        Limits asked = limits == null ? Limits.DEFAULTS : limits;
        tasks.create(id, issueId, requester, issue.audience(), scope.tools(),
                lower(asked.maxTurns(), l.maxTurns()),
                asked.budgetUsd() != null && asked.budgetUsd() > 0 ? Math.min(asked.budgetUsd(), props.budgetUsd())
                        : props.budgetUsd(),
                lower(asked.softDeadlineSeconds(), l.softDeadline()), lower(asked.hardDeadlineSeconds(), l.hardDeadline()));
        return new Created(id, scope);
    }

    private static int lower(Integer asked, int max) {
        return asked != null && asked > 0 ? Math.min(asked, max) : max;
    }

    private static Duration lower(Integer askedSeconds, Duration max) {
        return askedSeconds != null && askedSeconds > 0 && askedSeconds < max.toSeconds()
                ? Duration.ofSeconds(askedSeconds) : max;
    }
}
