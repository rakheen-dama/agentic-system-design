package com.agenticsystemdesign.llmfundamentals.grounding;

import com.agenticsystemdesign.llmfundamentals.policy.Policy;
import com.agenticsystemdesign.llmfundamentals.policy.Policy.Clause;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Checks the model's evidence before the answer is used. The model must cite a clause and quote it; this
 * checks, in code, that
 * <ol>
 *   <li>the clause exists in the policy version that governs this order (not an older one, not an invented id);</li>
 *   <li>the quote really is in that clause.</li>
 * </ol>
 * It can't prove the decision follows from the clause, but it turns "sounds right" into "points at real text",
 * and a confident answer with nothing behind it fails here instead of reaching the customer.
 */
public final class GroundingCheck {

    /** A quote shorter than this can't show which part of a clause supports a decision. */
    static final int MIN_QUOTE_WORDS = 3;

    private GroundingCheck() { }

    public record Verdict(boolean grounded, String reason) {

        static Verdict ok(String reason) {
            return new Verdict(true, reason);
        }

        static Verdict fail(String reason) {
            return new Verdict(false, reason);
        }
    }

    /**
     * @param applicable the version that governs the order
     * @param all        every version, to name a superseded citation when it happens
     */
    public static Verdict verify(String clauseId, String quote, Policy applicable, List<Policy> all) {
        Optional<Clause> clause = applicable.clause(clauseId);
        if (clause.isEmpty()) {
            Optional<Policy> other = all.stream().filter(p -> p != applicable && p.clause(clauseId).isPresent())
                    .findFirst();
            return other.map(p -> Verdict.fail("cites %s from policy %s, which does not govern this order (%s does)"
                            .formatted(clauseId, p.version(), applicable.version())))
                    .orElseGet(() -> Verdict.fail("cites clause '%s', which is not in policy %s"
                            .formatted(clauseId, applicable.version())));
        }
        String q = quote == null ? "" : normalise(quote);
        if (q.split(" ").length < MIN_QUOTE_WORDS || q.isBlank()) {
            // "." normalises to "", which every clause "contains": too short to be evidence of anything.
            return Verdict.fail("cites " + clause.get().id() + " without quoting enough of it to show what supports"
                    + " the decision");
        }
        if (!normalise(clause.get().text()).contains(q)) {
            return Verdict.fail("the quote is not in " + clause.get().id() + ": \"" + quote + "\"");
        }
        return Verdict.ok("quote found in " + clause.get().id() + " of policy " + applicable.version());
    }

    /** Case, spacing and trailing punctuation don't matter; words do. */
    static String normalise(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[\\s]+", " ").replaceAll("^[\\s\"'“”]+|[\\s.\"'“”]+$", "")
                .strip();
    }
}
