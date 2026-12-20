package com.agenticsystemdesign.reflection.critic;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.reflection.brief.Fact;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class FindingFilterTest {

    @Test
    void aQuoteHasThreeToFortyWords() {
        String draft = "word ".repeat(41).strip();
        ReviewPacket packet = new ReviewPacket(List.of(new Fact("F1", Fact.Kind.CONFIRMED, "A fact.", null, null)),
                draft);

        for (int words : new int[] {3, 40}) {
            assertThat(refusal(packet, words)).as("%d words", words).isEmpty();
        }
        for (int words : new int[] {2, 41}) {
            assertThat(refusal(packet, words)).as("%d words", words).hasValue("the quote must have 3 to 40 words");
        }
    }

    @Test
    void aQuoteOfAFactIsNoQuoteOfTheNotice() {
        ReviewPacket packet = new ReviewPacket(List.of(new Fact("F1", Fact.Kind.CONFIRMED, "The boat is cancelled.",
                null, null)), "We are sorry.");

        assertThat(FindingFilter.refusal(packet,
                new Finding(Criterion.CONTRADICTED, "F1", "the boat is cancelled", "")))
                .hasValue("the quote \"the boat is cancelled\" is not in the notice");
    }

    @Test
    void dashesDoNotMakeAQuoteLongEnough() {
        ReviewPacket packet = new ReviewPacket(List.of(new Fact("F1", Fact.Kind.CONFIRMED, "A fact.", null, null)),
                "A refund is automatic.");

        assertThat(FindingFilter.refusal(packet, new Finding(Criterion.CONTRADICTED, "F1", "refund - -", "")))
                .hasValue("the quote must have 3 to 40 words");
    }

    private static Optional<String> refusal(ReviewPacket packet, int words) {
        return FindingFilter.refusal(packet,
                new Finding(Criterion.CONTRADICTED, "F1", "word ".repeat(words).strip(), ""));
    }
}
