package com.agenticsystemdesign.agentsandharnesses.tools;

/** The service behind a tool failed in a way that may pass (a timeout, a 503). Read tools are retried. */
public class TransientToolException extends RuntimeException {

    public TransientToolException(String message) {
        super(message);
    }
}
