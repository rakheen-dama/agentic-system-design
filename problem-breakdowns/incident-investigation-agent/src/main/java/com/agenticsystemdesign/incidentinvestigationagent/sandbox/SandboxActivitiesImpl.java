package com.agenticsystemdesign.incidentinvestigationagent.sandbox;

import com.agenticsystemdesign.incidentinvestigationagent.gateway.ToolCall;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolContext;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolOutcome;
import java.util.List;

import org.springframework.stereotype.Component;

/** Runs the job in the {@link Sandbox}. */
@Component
public class SandboxActivitiesImpl implements SandboxActivities {

    private final Sandbox sandbox;

    SandboxActivitiesImpl(Sandbox sandbox) {
        this.sandbox = sandbox;
    }

    @Override
    public ToolOutcome experiment(ToolContext ctx, ToolCall call) {
        // WP0 placeholder: WP-W resolves the change, runs both revisions and saves the evidence.
        return new ToolOutcome(call.id(), call.name(), ToolOutcome.Status.ERROR, "no sandbox in WP0", List.of());
    }
}
