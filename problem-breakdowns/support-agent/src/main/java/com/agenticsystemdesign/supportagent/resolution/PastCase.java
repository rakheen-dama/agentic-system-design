package com.agenticsystemdesign.supportagent.resolution;

import java.time.Instant;

/** One line of the preloaded "recent support history": what was asked about an item and what was decided. */
public record PastCase(String caseId, Instant at, String orderId, String itemId, String itemName,
                       ActionStatus status, Decision decision, String detail) { }
