package com.agenticsystemdesign.supportagent.resolution;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Matches the safeguard to the risk: an eligible refund is HIGH (a rep approves it too) when its amount is above what
 * the agent may refund alone, or when the customer already has {@code maxRefunds30d} refunds issued or in flight in
 * the last 30 days; otherwise LOW (the customer's confirmation is enough). Pure; the reasons are written for the rep
 * and the model to read. The Resolution Service assesses at the check and again at the confirmation, under a
 * per-customer lock, so two chats can't both slip under the count.
 */
public final class RiskTiers {

    private RiskTiers() {
    }

    public record Limits(BigDecimal autoApproveMaxUsd, int maxRefunds30d) { }

    public record Assessment(Risk risk, String reasons) { }

    public static Assessment assess(BigDecimal amountUsd, int refundsLast30Days, Limits limits) {
        List<String> high = new ArrayList<>();
        if (amountUsd.compareTo(limits.autoApproveMaxUsd()) > 0) {
            high.add("%s is above the %s the agent may refund without a rep"
                    .formatted(RefundRules.usd(amountUsd), RefundRules.usd(limits.autoApproveMaxUsd())));
        }
        if (refundsLast30Days >= limits.maxRefunds30d()) {
            high.add("%d refunds in the last 30 days already (a rep approves from %d)"
                    .formatted(refundsLast30Days, limits.maxRefunds30d()));
        }
        if (high.isEmpty()) {
            return new Assessment(Risk.LOW, "%s is within %s; %d earlier refund(s) in 30 days".formatted(
                    RefundRules.usd(amountUsd), RefundRules.usd(limits.autoApproveMaxUsd()), refundsLast30Days));
        }
        return new Assessment(Risk.HIGH, String.join("; ", high));
    }
}
