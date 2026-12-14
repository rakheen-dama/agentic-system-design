package com.agenticsystemdesign.incidentinvestigationagent.catalog;

import java.time.Instant;

/**
 * What helped in an earlier investigation of a service: written only from a responder's confirmed cause, and shown
 * to the agent as a hint, never as evidence.
 */
public record Note(long id, String service, String symptoms, String queryHint, String explanation,
                   String investigationId, Instant createdAt) { }
