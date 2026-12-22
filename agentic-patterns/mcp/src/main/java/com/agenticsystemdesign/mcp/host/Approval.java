package com.agenticsystemdesign.mcp.host;

import io.modelcontextprotocol.modern.McpSchema.Tool;

/**
 * A person's yes to one exact tool definition on one server. Only {@link Approvals#approve} makes one, so nothing else
 * can produce what {@link ServerConnection#callIfUnchanged} asks for.
 */
public final class Approval {

    private final ServerConnection server;
    private final Tool tool;
    private final String fingerprint;

    Approval(ServerConnection server, Tool tool, String fingerprint) {
        this.server = server;
        this.tool = tool;
        this.fingerprint = fingerprint;
    }

    /** The name the model uses: our id for the server, then the tool's own name. */
    public String name() {
        return server.prefixed(tool);
    }

    public ServerConnection server() {
        return server;
    }

    /** The definition as the person saw it. */
    public Tool tool() {
        return tool;
    }

    public String fingerprint() {
        return fingerprint;
    }
}
