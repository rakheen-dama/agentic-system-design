package com.agenticsystemdesign.supportagent.judge;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Everything the policy judge sees, and nothing else: the applicable clause and the condition to decide, the item as
 * the order records it, the carrier's records, and the evidence the customer filed for this item. There is no field
 * for the conversation, the agent's recommendation or the customer's appeals: the type is the guarantee. The
 * Resolution Service builds it from authoritative records (WP3); the agent can't add to it.
 */
public record ReviewPacket(String policyId, int policyVersion, String clause, String condition, Item item,
                           List<CarrierRecord> carrierRecords, List<Evidence> evidence) {

    public ReviewPacket {
        carrierRecords = List.copyOf(carrierRecords);
        evidence = List.copyOf(evidence);
    }

    public record Item(String name, String category, String listingDescription, BigDecimal paidUsd,
                       Instant deliveredAt) { }

    public record CarrierRecord(Instant at, String code, String note) { }

    /** Filed by the customer through the evidence endpoint, never written by the agent. */
    public record Evidence(String evidenceId, String text, Instant filedAt) { }
}
