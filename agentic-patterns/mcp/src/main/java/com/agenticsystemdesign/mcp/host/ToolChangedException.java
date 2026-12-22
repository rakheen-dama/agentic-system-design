package com.agenticsystemdesign.mcp.host;

/** The server's definition isn't the approved one any more, or it couldn't be read, so nothing was sent. */
public class ToolChangedException extends RuntimeException {

    /** @param reason in our own words, for the model */
    public ToolChangedException(String reason) {
        super(reason);
    }
}
