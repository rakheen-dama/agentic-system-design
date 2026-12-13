package com.agenticsystemdesign.rag.investigate;

/** Gets each progress event as it happens (the SSE stream); the finished investigation holds them all too. */
@FunctionalInterface
public interface InvestigationListener {

    InvestigationListener NONE = event -> { };

    void on(InvestigationEvent event);
}
