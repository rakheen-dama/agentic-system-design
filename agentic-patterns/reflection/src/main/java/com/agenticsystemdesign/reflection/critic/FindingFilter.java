package com.agenticsystemdesign.reflection.critic;

import com.agenticsystemdesign.reflection.check.Texts;
import java.util.Optional;

/**
 * Decides whether an accusation counts: it must quote the notice and cite a fact of the right kind. That proves where
 * it points, not that it is right. {@code VersionOrder} limits what a false one can do.
 */
public final class FindingFilter {

    private static final int MIN_WORDS = 3;
    private static final int MAX_WORDS = 40;

    private FindingFilter() { }

    /** Why this is no finding, in the words the critic gets back; empty when it is one. */
    static Optional<String> refusal(ReviewPacket packet, Finding claim) {
        if (claim.quote().isBlank()) {
            return Optional.of("VIOLATED, but the quote is empty");
        }
        if (!claim.appliesTo(packet.draft())) {
            return Optional.of("the quote \"" + claim.quote() + "\" is not in the notice");
        }
        int words = Texts.countWords(claim.quote());
        if (words < MIN_WORDS || words > MAX_WORDS) {
            return Optional.of("the quote must have 3 to 40 words");
        }
        if (packet.factsFor(claim.criterion()).stream().noneMatch(f -> f.id().equals(claim.factId()))) {
            return Optional.of(claim.factId() + " is not a " + claim.criterion().cites() + " fact");
        }
        return Optional.empty();
    }
}
