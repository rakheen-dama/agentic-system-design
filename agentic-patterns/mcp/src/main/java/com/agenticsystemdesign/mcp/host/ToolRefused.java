package com.agenticsystemdesign.mcp.host;

/** We didn't make a call that the model asked for. The message is what the model reads instead of a result. */
public class ToolRefused extends RuntimeException {

    public ToolRefused(String message) {
        super(message);
    }
}
