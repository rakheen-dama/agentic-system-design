package com.agenticsystemdesign.reflection.version;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.reflection.check.CodeFailure;
import com.agenticsystemdesign.reflection.critic.Criterion;
import com.agenticsystemdesign.reflection.critic.Finding;
import com.agenticsystemdesign.reflection.critic.Review;
import com.agenticsystemdesign.reflection.version.VersionOrder.Standing;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class VersionHistoryTest {

    @Test
    void aRejectedVersionCanTurnOutToBeTheBest() {
        VersionHistory history = new VersionHistory();
        history.add("All boats run. Refunds are automatic.", Set.of(),
                review(Criterion.CONTRADICTED, "F1", "all boats run"));
        history.add("Nearly every boat runs.", Set.of(),
                review(Criterion.CONTRADICTED, "F2", "nearly every boat runs"));
        assertThat(history.best().number()).as("a fault against another fact is a trade-off").isEqualTo(1);
        assertThat(history.rejected()).hasValueSatisfying(v -> assertThat(v.number()).isEqualTo(2));

        // Version 3 fixes nothing either. But its review sees "refunds are automatic", which version 1 says too.
        history.add("All boats run on time. Refunds are automatic.", Set.of(),
                review(Criterion.CONTRADICTED, "F2", "refunds are automatic"));

        assertThat(history.best().number()).isEqualTo(2);
        assertThat(history.revisionsWithoutProgress()).as("the best version changed").isZero();
        assertThat(history.rejected()).as("the newest lost all the same, and the reviser should know why")
                .hasValueSatisfying(v -> assertThat(v.number()).isEqualTo(3));

        // An accusation that points at no text marks all versions alike, so version 2 still wins for what it fixed.
        VersionHistory doubted = new VersionHistory();
        doubted.add("All boats run.", Set.of(), review(Criterion.CONTRADICTED, "F1", "all boats run"));
        doubted.add("Some boats run.", Set.of(), new Review(true, List.of(), List.of(),
                List.of(new Review.Unproven(Criterion.OVERPROMISED, "F3", "no quote"))));
        assertThat(doubted.best().number()).isEqualTo(2);
    }

    @Test
    void theBestVersionIsNeverGivenUpForATradeOff() {
        VersionHistory history = new VersionHistory();
        history.add("All boats run. Refunds are automatic.", Set.of(),
                review(Criterion.CONTRADICTED, "F1", "all boats run"));
        history.add("All boats run. We hold every boat.", Set.of(),
                review(Criterion.CONTRADICTED, "F1", "all boats run"));
        history.add("Refunds are automatic.", Set.of(), review(Criterion.CONTRADICTED, "F2", "refunds are automatic"));
        assertThat(history.best().number()).as("version 1 has both faults, version 2 only the first").isEqualTo(2);

        // Version 4's only fault is one that version 2 shares. Version 2 no longer beats version 1, but version 3 does,
        // and it says the very thing that version 2 had removed.
        history.add("We hold every boat.", Set.of(), review(Criterion.CONTRADICTED, "F3", "we hold every boat"));

        assertThat(history.best().number()).isEqualTo(4);
    }

    @Test
    void onlyFixingSomethingWithoutBreakingAnythingIsBetter() {
        Set<CodeFailure> tooLong = Set.of(new CodeFailure(CodeFailure.Kind.TOO_LONG, null, null));
        Standing clean = new Standing(tooLong, Set.of());
        Standing accused = new Standing(tooLong, Set.of(finding("F1")));
        assertThat(VersionOrder.better(clean, accused)).isFalse();
        assertThat(VersionOrder.better(accused, clean)).isFalse();

        assertThat(VersionOrder.better(new Standing(Set.of(), Set.of(finding("F3"))),
                new Standing(Set.of(), Set.of(finding("F1"), finding("F2"))))).as("one new fault, two old").isFalse();
    }

    private static OpenPoint finding(String factId) {
        return new OpenPoint(OpenPoint.Kind.FINDING, Criterion.CONTRADICTED, factId);
    }

    private static Review review(Criterion criterion, String factId, String quote) {
        return new Review(true, List.of(), List.of(new Finding(criterion, factId, quote, "")), List.of());
    }
}
