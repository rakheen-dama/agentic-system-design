package com.agenticsystemdesign.incidentinvestigationagent.gateway;

/** The prompt plus the reply allowance doesn't fit the window the harness budgets for: compact or cut first. */
public class ContextOverflowException extends RuntimeException {

    public ContextOverflowException(Role role, int inputTokens, int replyTokens, int window) {
        super("%s call needs ~%d input + %d reply tokens; the window is %d".formatted(role, inputTokens, replyTokens,
                window));
    }
}
