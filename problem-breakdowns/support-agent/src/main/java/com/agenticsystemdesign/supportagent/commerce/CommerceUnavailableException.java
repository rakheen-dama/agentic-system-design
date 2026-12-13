package com.agenticsystemdesign.supportagent.commerce;

/**
 * Commerce didn't answer (a timeout, a dropped connection). The request may or may not have been carried out: the
 * outcome is unknown until it is looked up.
 */
public class CommerceUnavailableException extends RuntimeException {

    public CommerceUnavailableException(String message) {
        super(message);
    }
}
