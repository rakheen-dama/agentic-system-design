package com.agenticsystemdesign.incidentinvestigationagent.feedback;

import java.time.Instant;

/** @param updateSeq the update rated, or null for the investigation as a whole */
public record Feedback(long id, String investigationId, Integer updateSeq, Rating rating, String comment,
                       String responder, Instant createdAt) { }
