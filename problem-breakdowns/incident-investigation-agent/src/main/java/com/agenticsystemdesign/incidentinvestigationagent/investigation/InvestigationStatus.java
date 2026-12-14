package com.agenticsystemdesign.incidentinvestigationagent.investigation;

/** Where an investigation stands ({@code investigations.status}). */
public enum InvestigationStatus {
    QUEUED, INVESTIGATING, VERIFYING,
    /** A report was posted (any label but INCOMPLETE). */
    REPORTED,
    /** The hard limit stopped it: the report is built from saved findings, labelled INCOMPLETE. */
    INCOMPLETE,
    FAILED
}
