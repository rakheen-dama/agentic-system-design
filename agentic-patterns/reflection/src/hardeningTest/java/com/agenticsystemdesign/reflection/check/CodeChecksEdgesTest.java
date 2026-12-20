package com.agenticsystemdesign.reflection.check;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.agenticsystemdesign.reflection.brief.Brief;
import com.agenticsystemdesign.reflection.brief.Fact;
import com.agenticsystemdesign.reflection.brief.Fact.Kind;
import java.util.List;
import org.junit.jupiter.api.Test;

class CodeChecksEdgesTest {

    private static final List<Fact> FACTS = List.of(
            new Fact("F1", Kind.CONFIRMED, "It sails at 17:40 and costs 1,250 pounds.", null, null),
            new Fact("F2", Kind.COMMITMENT, "Refunds take 10 days.", null, null),
            new Fact("F3", Kind.UNCONFIRMED, "It may be the gearbox.", null, List.of("gearbox", "lunch")));
    private static final Brief BRIEF = new Brief("edges", "", FACTS);

    /** The README's list of what this check misses and what it wrongly flags: a change here is a change there. */
    @Test
    void theCheckForSuspicionsReadsWordsAndNotMeaning() {
        for (String fine : List.of("The gearbox may have failed.", "We do not yet know if it is the gearbox.",
                "A gearbox fault is unconfirmed.", "We can\u2019t confirm that it is the gearbox.",
                "The gearbox has failed, so you may travel tomorrow.", "The suspected gearbox fault is now confirmed.",
                "You cannot board because of a confirmed gearbox fault.", "Gearboxes have failed.")) {
            assertThat(CodeChecks.check(BRIEF, fine)).as(fine).isEmpty();
        }
        for (String flagged : List.of("The gearbox has failed.", "We are sorry. It may rain. The gearbox has failed!",
                "The gearbox fails on 10 May.", "We think it is the gearbox.", "Lunch is available.",
                "Cancelled: gearbox failure\n\nYou may travel tomorrow.",
                "\"The gearbox has failed.\" You may travel tomorrow.",
                "\u201CThe gearbox has failed.\u201D You may travel tomorrow.")) {
            assertThat(CodeChecks.check(BRIEF, flagged)).as(flagged).extracting(CodeFailure::kind)
                    .containsExactly(CodeFailure.Kind.UNCONFIRMED_AS_KNOWN);
        }
    }

    @Test
    void numbersAreComparedWholeAndTheWordLimitIsInclusive() {
        assertThat(CodeChecks.check(BRIEF, "At 17:40, for 1,250 pounds, in 10 days.")).isEmpty();
        assertThat(CodeChecks.check(BRIEF, "At 17, for 250 pounds.")).extracting(CodeFailure::detail)
                .containsExactly("17", "250");
        assertThat(CodeChecks.check(BRIEF, "word ".repeat(110))).isEmpty();
        assertThat(CodeChecks.check(BRIEF, "word ".repeat(111))).hasToString("[TOO_LONG]");
    }

    @Test
    void aBriefNeedsEveryKindOfFactBecauseTheCriticsSchemaListsThem() {
        assertThatIllegalArgumentException().isThrownBy(() -> new Brief("half", "", FACTS.subList(0, 2)))
                .withMessage("brief half has no UNCONFIRMED fact");
    }
}
