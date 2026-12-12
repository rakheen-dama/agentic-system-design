package com.agenticsystemdesign.contextengineering.gateway;

/** Sees every call the gateway completes: the exact request and what came back (the ContextLedger). */
@FunctionalInterface
public interface CallObserver {

    CallObserver NONE = (request, response) -> { };

    void onCall(ModelRequest request, ModelResponse response);
}
