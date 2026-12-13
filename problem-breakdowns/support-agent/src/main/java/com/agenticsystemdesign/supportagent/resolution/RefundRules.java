package com.agenticsystemdesign.supportagent.resolution;

import com.agenticsystemdesign.supportagent.judge.JudgeVerdict.Verdict;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * Decides a refund check from the governing policy's rule and the order's facts. Pure: no I/O, no framework, and no
 * input from the model except the reason it picked. The amount is never decided here: it is the line's refundable
 * balance, from commerce.
 *
 * <p>In order: nothing left to refund, no policy (a gap: a person), not delivered, reported too late, a fixed outcome
 * (return first, a specialist, no refund), a promotion that allows store credit only, a condition the judge decides,
 * and last the amount rule (refund without a return up to the policy's maximum, else its {@code over_max}).
 */
public final class RefundRules {

    private RefundRules() {
    }

    /** What the order says about the item when the check runs. {@code deliveredOn} is null if it hasn't arrived. */
    public record Facts(BigDecimal refundableUsd, LocalDate deliveredOn, LocalDate today) { }

    /** A {@link Decision}, or JUDGE: the rule has a condition only judgment can decide (the detail is its text). */
    public enum Kind { ELIGIBLE, INELIGIBLE, RETURN_REQUIRED, NEEDS_EVIDENCE, NEEDS_PERSON, JUDGE }

    public record Ruling(Kind kind, String detail) {

        public Decision decision() {
            if (kind == Kind.JUDGE) {
                throw new IllegalStateException("a JUDGE ruling has no decision until the judge has ruled");
            }
            return Decision.valueOf(kind.name());
        }
    }

    /**
     * @param rule            the governing policy version's rule, or null if no policy governs this claim
     * @param promotionRules  rules of the promotion versions that govern the purchase (they modify, never replace)
     */
    public static Ruling decide(Reason reason, JsonNode rule, List<JsonNode> promotionRules, Facts facts) {
        if (facts.refundableUsd().signum() <= 0) {
            return new Ruling(Kind.INELIGIBLE, "nothing left to refund: this item has been refunded in full");
        }
        if (rule == null) {
            return new Ruling(Kind.NEEDS_PERSON,
                    "no policy covers a " + reason + " claim for this item: a specialist decides (a policy gap)");
        }
        if (facts.deliveredOn() == null) {
            return new Ruling(Kind.INELIGIBLE, "the order hasn't been delivered yet");
        }
        long days = ChronoUnit.DAYS.between(facts.deliveredOn(), facts.today());
        if (rule.has("report_within_days") && days > rule.get("report_within_days").asInt()) {
            return new Ruling(Kind.INELIGIBLE, "reported %d days after delivery; this policy allows %d"
                    .formatted(days, rule.get("report_within_days").asInt()));
        }
        if (rule.has("outcome")) {
            return outcome(Kind.valueOf(rule.get("outcome").asString()));
        }
        for (JsonNode promotion : promotionRules) {
            boolean applies = "*".equals(promotion.path("reason").asString(""))
                    || reason.name().equals(promotion.path("reason").asString(""));
            if (applies && !promotion.path("cash_refund").asBoolean(true)) {
                return new Ruling(Kind.NEEDS_PERSON, "store credit only under the order's promotion: a specialist "
                        + "issues credit");
            }
        }
        if (rule.has("judgment_condition")) {
            return new Ruling(Kind.JUDGE, rule.get("judgment_condition").asString());
        }
        return amountRule(rule, facts.refundableUsd());
    }

    /** What the judge's verdict on the rule's condition means for the refund. */
    public static Ruling afterJudgment(JsonNode rule, Verdict verdict, String reasoning, BigDecimal refundableUsd) {
        return switch (verdict) {
            case MEETS -> {
                Ruling amount = amountRule(rule, refundableUsd);
                yield new Ruling(amount.kind(), "the policy judge found the condition met; " + amount.detail());
            }
            case NOT_MEETS -> new Ruling(Kind.INELIGIBLE, "the policy judge found the condition not met: " + reasoning);
            case NEEDS_EVIDENCE -> new Ruling(Kind.NEEDS_EVIDENCE, "the customer needs to file evidence that shows: "
                    + rule.path("judgment_condition").asString("") + " (" + reasoning + ")");
            case UNDECIDED -> new Ruling(Kind.NEEDS_PERSON, "the policy judge couldn't decide; a specialist reviews it");
        };
    }

    /** Refund without a return up to the policy's maximum; above it, the policy's {@code over_max}. */
    static Ruling amountRule(JsonNode rule, BigDecimal refundableUsd) {
        if (!rule.has("refund_without_return_max_usd")) {
            return new Ruling(Kind.NEEDS_PERSON, "this policy sets no amount the agent may refund: a specialist decides");
        }
        BigDecimal max = rule.get("refund_without_return_max_usd").decimalValue();
        if (refundableUsd.compareTo(max) <= 0) {
            return new Ruling(Kind.ELIGIBLE, "refund %s without a return (this policy refunds up to %s)"
                    .formatted(usd(refundableUsd), usd(max)));
        }
        Kind over = Kind.valueOf(rule.path("over_max").asString("NEEDS_PERSON"));
        return new Ruling(over, "%s is above the %s this policy refunds without a return: %s".formatted(
                usd(refundableUsd), usd(max), over == Kind.RETURN_REQUIRED ? "the item comes back first"
                        : "a specialist decides"));
    }

    private static Ruling outcome(Kind kind) {
        return new Ruling(kind, switch (kind) {
            case RETURN_REQUIRED -> "this policy refunds only after the item is returned";
            case NEEDS_PERSON -> "a specialist handles this under this policy";
            case INELIGIBLE -> "this policy doesn't allow a refund";
            default -> throw new IllegalArgumentException("not a policy outcome: " + kind);
        });
    }

    static String usd(BigDecimal amount) {
        return "$" + amount.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}
