package com.agenticsystemdesign.mcp.host;

/** A server gave no result. The message is ours, with the server's own words, if any, marked as outside text. */
public class ServerException extends RuntimeException {

    public ServerException(String message, Throwable cause) {
        super(message, cause);
    }
}
