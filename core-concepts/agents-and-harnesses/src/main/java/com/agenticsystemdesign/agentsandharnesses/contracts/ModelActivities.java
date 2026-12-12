package com.agenticsystemdesign.agentsandharnesses.contracts;

import io.temporal.activity.ActivityInterface;

/** Model calls, on the rate-limited {@link TaskQueues#MODEL_CALLS} queue. */
@ActivityInterface(namePrefix = "Model")
public interface ModelActivities {

    /**
     * Builds the context from the run record, calls the model through the gateway within {@code maxCostUsd}, and
     * records the reply at its seq before returning it. Idempotent per seq: a retry returns the recorded turn.
     * Heartbeats while the call is in flight, so a cancelled run (hard deadline) stops waiting for it.
     */
    ModelTurn nextTurn(ModelTurnRequest request);
}
