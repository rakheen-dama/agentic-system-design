package com.agenticsystemdesign.supportagent.cases;

import java.time.Instant;

/** A case's row: who it belongs to and who handles it now. */
public record CaseRef(String caseId, String customerId, Owner owner, String repId, String status,
                      Instant createdAt) { }
