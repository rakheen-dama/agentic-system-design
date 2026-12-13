package com.agenticsystemdesign.supportagent.handoff;

import java.time.Instant;

/** A case in the human queue, as the rep console lists it. */
public record Ticket(String ticketId, String caseId, String reason, String summary, String status, String repId,
                     Instant queuedAt) { }
