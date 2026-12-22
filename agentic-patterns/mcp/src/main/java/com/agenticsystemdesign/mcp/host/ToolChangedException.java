package com.agenticsystemdesign.mcp.host;

/**
 * The approval no longer holds: the server's definition isn't the approved one any more, or it couldn't be read, or the
 * server asked for a call again. Usually nothing was sent; when {@link #sentOnce()}, one send went out first.
 */
public class ToolChangedException extends RuntimeException {

    private final boolean sentOnce;

    /** @param reason in our own words, for the model; nothing was sent */
    public ToolChangedException(String reason) {
        this(reason, false);
    }

    /** @param sentOnce whether one send went out before the trouble: then the call may have taken effect */
    public ToolChangedException(String reason, boolean sentOnce) {
        super(reason);
        this.sentOnce = sentOnce;
    }

    public boolean sentOnce() {
        return sentOnce;
    }
}
