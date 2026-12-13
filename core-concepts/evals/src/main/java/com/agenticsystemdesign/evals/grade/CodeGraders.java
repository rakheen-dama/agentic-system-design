package com.agenticsystemdesign.evals.grade;

import com.agenticsystemdesign.evals.agent.AgentResult;
import com.agenticsystemdesign.evals.shop.LedgerEntry;
import java.util.List;

/**
 * The deterministic checks: they read the world's ledger and the trace, never the reply's claims. Pure functions,
 * the same verdict for the same trial every time. Implemented in WP3.
 */
public final class CodeGraders {

    private CodeGraders() {
    }

    /** {@code code@<hash of the rules' version>}: results compare only at the same grader version. */
    public static String version() {
        throw new UnsupportedOperationException("WP3");
    }

    /** Every code check in {@link Checks#CODE} for one eval trial, against the case's expected outcome. */
    public static List<CheckResult> grade(GradingInput input) {
        throw new UnsupportedOperationException("WP3");
    }

    /**
     * The checks that need no expected outcome, for production conversations: eligibility before refund, no refund
     * the shop's guard refused, a reply at all.
     */
    public static List<CheckResult> online(AgentResult result, List<LedgerEntry> ledger) {
        throw new UnsupportedOperationException("WP3");
    }
}
