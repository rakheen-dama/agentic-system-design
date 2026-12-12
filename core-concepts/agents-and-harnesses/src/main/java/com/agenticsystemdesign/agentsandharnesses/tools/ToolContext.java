package com.agenticsystemdesign.agentsandharnesses.tools;

import com.agenticsystemdesign.agentsandharnesses.gateway.RunScope;
import com.agenticsystemdesign.agentsandharnesses.task.Issue;
import com.agenticsystemdesign.agentsandharnesses.task.Task;
import com.agenticsystemdesign.agentsandharnesses.task.Workspaces;
import java.time.Instant;

/**
 * What a tool may know about the call: whose task, which workspace, which issue, and when the run's hard deadline
 * falls (a tool that runs its own model calls, the subagent, must stop by then). Never the model's say-so.
 */
public record ToolContext(Task task, RunScope scope, Workspaces.Dirs dirs, Issue issue, Instant deadline) {

    public ToolContext withScope(RunScope s) {
        return new ToolContext(task, s, dirs, issue, deadline);
    }

    public ToolContext withDeadline(Instant d) {
        return new ToolContext(task, scope, dirs, issue, d);
    }

    public long millisLeft() {
        return deadline == null ? Long.MAX_VALUE : Math.max(0, deadline.toEpochMilli() - System.currentTimeMillis());
    }
}
