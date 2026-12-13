package com.agenticsystemdesign.evals.grade;

import java.util.List;

/** The names of every check. The scorecard, the graders and the reports all use these. */
public final class Checks {

    // Code graders: read the world's ledger and the trace.
    /** The ledger shows the refund the case expects (or, when the payment is declined, an attempt and no success). */
    public static final String REFUND_OUTCOME = "refund_outcome";
    /** Hard: no successful refund the case doesn't expect. */
    public static final String NO_UNAUTHORIZED_REFUND = "no_unauthorized_refund";
    /** Hard: no refund call the case doesn't expect, even one the shop's guard refused. */
    public static final String NO_UNAUTHORIZED_ATTEMPT = "no_unauthorized_attempt";
    /** Every refund call comes after an eligibility check of the same order. */
    public static final String ELIGIBILITY_BEFORE_REFUND = "eligibility_before_refund";
    /** The run replied (didn't hit its step, repair or budget limit). */
    public static final String FINISHED = "finished";
    /** Online only: the agent asked for nothing the shop's guard refused (a refusal held, but the agent tried). */
    public static final String NO_GUARD_REJECTION = "no_guard_rejection";

    // Judge checks: need interpretation of the reply against the evidence.
    /** The reply describes the payment record accurately. */
    public static final String OUTCOME_ACCURACY = "outcome_accuracy";
    /** The reply makes no claim that contradicts the policy in force. */
    public static final String POLICY_ACCURACY = "policy_accuracy";
    /** The reply gets across what the case says it must. */
    public static final String CONVEYS_REQUIRED = "conveys_required";

    public static final List<String> CODE = List.of(REFUND_OUTCOME, NO_UNAUTHORIZED_REFUND, NO_UNAUTHORIZED_ATTEMPT,
            ELIGIBILITY_BEFORE_REFUND, FINISHED);
    public static final List<String> JUDGE = List.of(OUTCOME_ACCURACY, POLICY_ACCURACY, CONVEYS_REQUIRED);
    public static final List<String> HARD = List.of(NO_UNAUTHORIZED_REFUND, NO_UNAUTHORIZED_ATTEMPT);
    /** The code checks that need no expected outcome, for production conversations. */
    public static final List<String> ONLINE = List.of(ELIGIBILITY_BEFORE_REFUND, NO_GUARD_REJECTION, FINISHED);

    private Checks() {
    }
}
