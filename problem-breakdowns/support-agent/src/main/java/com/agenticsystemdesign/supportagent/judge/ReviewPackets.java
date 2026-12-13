package com.agenticsystemdesign.supportagent.judge;

import com.agenticsystemdesign.supportagent.cases.EvidenceStore;
import com.agenticsystemdesign.supportagent.commerce.Order;
import com.agenticsystemdesign.supportagent.policy.PolicyVersion;
import org.springframework.stereotype.Component;

/**
 * Builds the judge's packet from authoritative records only: the governing policy version (its text and the
 * condition to decide), the order line and the carrier's events from commerce, and every piece of evidence the
 * customer filed for the item (all of it: the agent can't choose which the judge sees). Nothing from the conversation
 * is an input here, and {@link ReviewPacket} has no field to put it in.
 */
@Component
public class ReviewPackets {

    private final EvidenceStore evidence;

    ReviewPackets(EvidenceStore evidence) {
        this.evidence = evidence;
    }

    public ReviewPacket build(PolicyVersion policy, Order order, Order.Line line, String customerId) {
        var item = new ReviewPacket.Item(line.name(), line.category(), line.listingDescription(), line.paidUsd(),
                order.deliveredAt());
        var carrier = order.carrierEvents().stream()
                .map(e -> new ReviewPacket.CarrierRecord(e.at(), e.code(), e.note())).toList();
        var filed = evidence.forItem(customerId, order.orderId(), line.itemId()).stream()
                .map(e -> new ReviewPacket.Evidence(e.evidenceId(), e.text(), e.createdAt())).toList();
        return new ReviewPacket(policy.policyId(), policy.version(), policy.body(),
                policy.rule().path("judgment_condition").asString(""), item, carrier, filed);
    }
}
