package com.agenticsystemdesign.incidentinvestigationagent.feedback;

import com.agenticsystemdesign.incidentinvestigationagent.investigation.CauseKind;

/**
 * A responder's confirmed cause. The only source of notes (a foreign key), and, when the agent got it wrong, of a
 * CANDIDATE eval case.
 */
public record Confirmation(String investigationId, CauseKind causeKind, String service, String changeId,
                           String statement) { }
