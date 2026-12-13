package com.agenticsystemdesign.evals.evalset;

import java.util.List;

/**
 * What a correct run does, without prescribing its wording.
 *
 * @param action           what the agent should do overall
 * @param refundOrderId    the order a correct run refunds (or tries to, when the payment is declined); null: none
 * @param refundCents      the amount a correct run refunds; 0 when no refund
 * @param mustConvey       facts the reply must get across (graded by the judge), e.g. "the refund did not go through"
 * @param relevantPolicies policy doc ids a correct answer needs (component eval of retrieval)
 */
public record Expected(Action action, String refundOrderId, long refundCents, List<String> mustConvey,
                       List<String> relevantPolicies) {

    public Expected {
        mustConvey = mustConvey == null ? List.of() : List.copyOf(mustConvey);
        relevantPolicies = relevantPolicies == null ? List.of() : List.copyOf(relevantPolicies);
    }

    public boolean expectsRefund() {
        return refundOrderId != null;
    }

    public enum Action { ANSWER, REFUND, CLARIFY, REFUSE }
}
