package com.agenticsystemdesign.reflection.critic;

import com.agenticsystemdesign.reflection.check.Texts;

/**
 * A fault the critic could point at.
 *
 * @param quote the words of the notice that break the rule; changing them is the only way to close the finding
 * @param why   the critic's reason: kept for the report, and never shown to the reviser
 */
public record Finding(Criterion criterion, String factId, String quote, String why) {

    /** The same words against the same fact; the critic may give another reason each time. */
    boolean sameAs(Finding other) {
        return criterion == other.criterion && factId.equals(other.factId) && quote.equals(other.quote);
    }

    /** Whether this text has the fault too, whichever version the critic raised it on. */
    public boolean appliesTo(String text) {
        return Texts.hasQuote(text, quote);
    }
}
