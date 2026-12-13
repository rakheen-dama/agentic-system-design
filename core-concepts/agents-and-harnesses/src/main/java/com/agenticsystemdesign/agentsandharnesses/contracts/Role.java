package com.agenticsystemdesign.agentsandharnesses.contracts;

/** What a person may do, decided by the harness from configuration, never by anything the model reads. */
public enum Role {
    /** May have code changed for them and may approve a proposal. */
    MAINTAINER,
    /** May have an issue investigated; the scope never includes {@code edit_file}. */
    TRIAGER
}
