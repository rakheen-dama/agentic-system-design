package com.agenticsystemdesign.agentsandharnesses.tools;

/**
 * A mistake the model can fix (a missing file, garbled arguments, an edit that matches twice). It becomes an ERROR
 * result the model reads, never an activity failure: retrying the same call would fail the same way.
 */
class ToolError extends RuntimeException {

    ToolError(String message) {
        super(message);
    }

    /** A path outside the workspace: REFUSED, since the run may not touch it at all. */
    static final class Refused extends ToolError {

        Refused(String message) {
            super(message);
        }
    }
}
