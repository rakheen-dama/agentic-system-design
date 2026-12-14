package com.agenticsystemdesign.personalassistant.broker;

/**
 * Where an action stands. The broker moves it, each move one conditional UPDATE from the state it must be in:
 * <pre>
 * AWAITING_APPROVAL -> APPROVED (the user, on their own channel) | REJECTED (the user) | VOIDED (the task changed)
 * APPROVED          -> EXECUTING (the executor, if the binding hash still matches) | VOIDED (the task changed)
 * EXECUTING         -> DONE | FAILED | UNKNOWN (sent, but whether it happened can't be told)
 * UNKNOWN           -> DONE | APPROVED (the user says it happened / didn't, try again)
 * </pre>
 * Low-risk kinds start APPROVED by policy. Nothing moves an action out of EXECUTING but the executor.
 */
public enum ActionStatus {
    AWAITING_APPROVAL, APPROVED, REJECTED, VOIDED, EXECUTING, DONE, FAILED, UNKNOWN;

    /** No further move without a person. */
    public boolean settled() {
        return this == REJECTED || this == VOIDED || this == DONE || this == FAILED;
    }
}
