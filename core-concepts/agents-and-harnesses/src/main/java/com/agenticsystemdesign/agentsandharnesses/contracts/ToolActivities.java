package com.agenticsystemdesign.agentsandharnesses.contracts;

import io.temporal.activity.ActivityInterface;

/** Tool calls, on the {@link TaskQueues#AGENT_RUNS} queue. */
@ActivityInterface(namePrefix = "Tool")
public interface ToolActivities {

    /**
     * Runs one call in a freshly materialised workspace and records the result at its seq. A mistake the model can
     * fix (bad path, garbled arguments) is an ERROR outcome, not an exception; a transient failure (the code host
     * timing out) throws, so Temporal retries it. Idempotent per seq, edits included.
     */
    ToolOutcome run(ToolRequest request);
}
