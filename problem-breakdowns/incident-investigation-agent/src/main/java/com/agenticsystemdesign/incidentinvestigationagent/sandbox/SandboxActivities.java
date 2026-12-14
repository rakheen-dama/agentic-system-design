package com.agenticsystemdesign.incidentinvestigationagent.sandbox;

import com.agenticsystemdesign.incidentinvestigationagent.gateway.ToolCall;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolContext;
import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolOutcome;

import io.temporal.activity.ActivityInterface;

/** The experiment, on its own task queue: only the {@code sandbox} worker has Docker. */
@ActivityInterface(namePrefix = "Sandbox")
public interface SandboxActivities {

    String TASK_QUEUE = "sandbox";

    /**
     * The verifier's {@code run_experiment{change_id, scenario}} tool call: resolves the change to its repo and the
     * revisions before and after it, runs the scenario's captured request against both in the sandbox, saves the
     * comparison as evidence (harness-written) and returns what the model sees. Owned by WP-W.
     */
    ToolOutcome experiment(ToolContext ctx, ToolCall call);
}
