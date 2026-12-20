package com.agenticsystemdesign.reflection.write;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.reflection.brief.Brief;
import com.agenticsystemdesign.reflection.brief.Briefs;
import com.agenticsystemdesign.reflection.check.CodeFailure;
import com.agenticsystemdesign.reflection.check.CodeFailure.Kind;
import com.agenticsystemdesign.reflection.critic.Criterion;
import com.agenticsystemdesign.reflection.critic.Finding;
import com.agenticsystemdesign.reflection.critic.Review;
import com.agenticsystemdesign.reflection.version.VersionHistory;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class RevisionOrderTest {

    private static final Brief BRIEF = new Briefs().find("tolm-wind").orElseThrow();

    @Test
    void aRejectedRevisionIsExplainedOnlyWhenCodeKnowsWhy() {
        VersionHistory history = new VersionHistory();
        history.add("All boats are cancelled.", Set.of(), review("F1", "all boats are cancelled"));
        assertThat(RevisionOrder.of(BRIEF, history).instructions()).as("nothing was rejected yet").hasSize(1);

        history.add("We pay for hotels.", Set.of(), review("F2", "we pay for hotels"));
        RevisionOrder order = RevisionOrder.of(BRIEF, history);
        assertThat(order.text()).isEqualTo("All boats are cancelled.");
        assertThat(order.instructions()).hasSize(2).last().isEqualTo("An earlier revision was rejected because it said "
                + "\"we pay for hotels\". Rule: Say nothing that a CONFIRMED fact rules out.");

        // Version 3's review sees a fault that version 1 shares: the reviser of version 1 is told of both.
        history.add("All boats are cancelled. The wind drops.", Set.of(), review("F3", "all boats are cancelled"));
        assertThat(history.best().number()).isEqualTo(1);
        assertThat(RevisionOrder.of(BRIEF, history).instructions()).filteredOn(line -> line.startsWith("Rule:"))
                .hasSize(2);

        VersionHistory unreviewed = new VersionHistory();
        unreviewed.add("All boats are cancelled.", Set.of(), review("F1", "all boats are cancelled"));
        unreviewed.add("Some boats are cancelled.", Set.of(), Review.NONE);
        assertThat(RevisionOrder.of(BRIEF, unreviewed).instructions()).as("nothing known against it").hasSize(1);
    }

    @Test
    void aRejectionNamesOnlyWhatTheRevisionBroke() {
        CodeFailure missing = new CodeFailure(Kind.MISSING_DETAIL, "F1", "08:00");
        CodeFailure alsoMissing = new CodeFailure(Kind.MISSING_DETAIL, "F1", "10:30");
        VersionHistory history = new VersionHistory();
        history.add("Short.", Set.of(missing, alsoMissing), Review.NONE);
        history.add("word ".repeat(120), Set.of(alsoMissing, new CodeFailure(Kind.TOO_LONG, null, null)), Review.NONE);

        assertThat(RevisionOrder.of(BRIEF, history).instructions()).last().isEqualTo("An earlier revision was rejected "
                + "because of this: The notice has 120 words. Shorten it to at most 110 words.");
    }

    private static Review review(String factId, String quote) {
        return new Review(true, List.of(), List.of(new Finding(Criterion.CONTRADICTED, factId, quote, "")), List.of());
    }
}
