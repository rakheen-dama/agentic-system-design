package com.agenticsystemdesign.incidentinvestigationagent.world;

/** A source system refused a credential: unknown, or without the scope the operation needs. */
public class CredentialRefusedException extends RuntimeException {

    public CredentialRefusedException(String message) {
        super(message);
    }
}
