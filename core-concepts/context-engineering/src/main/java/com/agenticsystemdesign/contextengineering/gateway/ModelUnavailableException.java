package com.agenticsystemdesign.contextengineering.gateway;

/** The provider kept failing (or failed in a way retrying can't fix), so the gateway gave up. */
public class ModelUnavailableException extends RuntimeException {

    public ModelUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
