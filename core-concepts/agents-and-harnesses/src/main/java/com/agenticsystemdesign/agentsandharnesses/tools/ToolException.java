package com.agenticsystemdesign.agentsandharnesses.tools;

/** A request the tool can't serve (no such file, old_text not found). The message goes back to the model. */
public class ToolException extends RuntimeException {

    public ToolException(String message) {
        super(message);
    }
}
