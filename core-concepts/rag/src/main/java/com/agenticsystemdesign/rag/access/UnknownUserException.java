package com.agenticsystemdesign.rag.access;

/** The caller isn't in the directory: they get no scope, so they can't search at all. */
public class UnknownUserException extends RuntimeException {

    public UnknownUserException(String userId) {
        super("unknown user: " + userId);
    }
}
