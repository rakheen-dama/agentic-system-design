package com.agenticsystemdesign.agentsandharnesses.gateway;

import java.time.Instant;

/**
 * Sees every call the gateway completes, before its budget reservation is released, so the spend is always counted
 * somewhere: in flight or in the trace (which is the durable ledger).
 */
@FunctionalInterface
public interface CallObserver {

    CallObserver NONE = (request, response, startedAt, estimatedInputTokens) -> { };

    /** @param estimatedInputTokens the gateway's estimate before sending, to compare with the real count */
    void onCall(ModelRequest request, ModelResponse response, Instant startedAt, int estimatedInputTokens);
}
