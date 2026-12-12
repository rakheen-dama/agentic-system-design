package com.agenticsystemdesign.agentsandharnesses.approval;

import java.time.Instant;

/** One request to publish: exactly what the approver sees and approves (the destination and the diff). */
public record Approval(long id, String taskId, String destination, String summary, String diff, String tests,
                       String fingerprint, String status, String decidedBy, String note, Instant createdAt) {

    public String ref() {
        return "P-" + id;
    }
}
