package com.agenticsystemdesign.personalassistant.broker;

/** A decision on an action that has moved on (voided, decided, changed): HTTP 409. */
public class ApprovalConflictException extends RuntimeException {

    public ApprovalConflictException(String message) {
        super(message);
    }
}
