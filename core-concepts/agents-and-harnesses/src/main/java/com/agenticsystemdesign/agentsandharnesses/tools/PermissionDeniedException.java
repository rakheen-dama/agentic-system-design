package com.agenticsystemdesign.agentsandharnesses.tools;

/**
 * A request the harness refuses on policy: a path outside the workspace, a destination not on the allow-list. The
 * model is told why, so it can correct itself; the trace records it as DENIED.
 */
public class PermissionDeniedException extends ToolException {

    public PermissionDeniedException(String message) {
        super(message);
    }
}
