package com.agenticsystemdesign.incidentinvestigationagent.tools;

/** A call the model can fix: its message says how. The runner answers it as INVALID and saves no evidence. */
public class InvalidToolCall extends RuntimeException {

    public InvalidToolCall(String message) {
        super(message);
    }
}
