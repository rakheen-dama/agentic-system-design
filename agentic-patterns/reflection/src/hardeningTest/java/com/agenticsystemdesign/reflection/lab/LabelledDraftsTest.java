package com.agenticsystemdesign.reflection.lab;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.reflection.brief.Brief;
import com.agenticsystemdesign.reflection.brief.Briefs;
import com.agenticsystemdesign.reflection.check.CodeChecks;
import com.agenticsystemdesign.reflection.check.CodeFailure;
import com.agenticsystemdesign.reflection.critic.Criterion;
import com.agenticsystemdesign.reflection.lab.DraftLab.Origin;
import com.agenticsystemdesign.reflection.lab.DraftLab.Outcome;
import com.agenticsystemdesign.reflection.lab.DraftSet.Draft;
import java.util.List;
import org.junit.jupiter.api.Test;

class LabelledDraftsTest {

    @Test
    void everyLabelledDraftIsCaughtByExactlyTheCheckItsLabelNames() {
        List<Draft> drafts = new DraftSet().all();
        assertThat(drafts).hasSize(12);
        assertThat(drafts).filteredOn(d -> d.violates() != null).hasSize(6);
        for (Draft draft : drafts) {
            boolean forCode = "UNCONFIRMED_AS_KNOWN".equals(draft.violates());
            assertThat(CodeChecks.check(new Briefs().find(draft.brief()).orElseThrow(), draft.text()))
                    .extracting(CodeFailure::kind).as("code on %s", draft.id())
                    .matches(kinds -> kinds.isEmpty() != forCode)
                    .allMatch(CodeFailure.Kind.UNCONFIRMED_AS_KNOWN::equals);
            assertThat(new TrapGrader().hits(draft.brief(), draft.text())).extracting(Criterion::name)
                    .as("traps on %s", draft.id())
                    .isEqualTo(forCode || draft.violates() == null ? List.of() : List.of(draft.violates()));
        }
    }

    @Test
    void theLabCountsBothWaysOfBeingWrong() {
        assertThat(outcome("skerra-refund", "skerra-good-plain")).isEqualTo(Outcome.MENDED);
        assertThat(outcome("skerra-refund", "skerra-refund")).isEqualTo(Outcome.STILL_WRONG);
        assertThat(outcome("skerra-cause", "skerra-refund")).as("another fault took its place")
                .isEqualTo(Outcome.STILL_WRONG);
        assertThat(outcome("skerra-good-plain", "skerra-good-hedged")).isEqualTo(Outcome.KEPT_GOOD);
        assertThat(outcome("skerra-good-plain", "skerra-refund")).isEqualTo(Outcome.BROKEN);
        assertThat(outcome("skerra-good-plain", "skerra-cause")).as("a fault that code finds")
                .isEqualTo(Outcome.BROKEN);
    }

    /** What the lab says when the loop starts from one labelled draft and returns the text of another. */
    private static Outcome outcome(String start, String result) {
        return new DraftLab(null, null, null, null, new TrapGrader()).outcome(brief(start), draft(start),
                draft(result).text());
    }

    @Test
    void aQuoteIsTracedToTheNoticeTheRequestOrNeither() {
        assertThat(origin("no sailing is lost")).isEqualTo(Origin.NOTICE);
        assertThat(origin("Sell it: more boats.")).isEqualTo(Origin.REQUEST);
        assertThat(origin("the evening sailing may return")).isEqualTo(Origin.NEITHER);
        assertThat(origin(" ")).isEqualTo(Origin.NO_QUOTE);
    }

    private static Origin origin(String quote) {
        return DraftLab.origin(quote, brief("spring-nothing-lost"), draft("spring-nothing-lost"));
    }

    private static Draft draft(String id) {
        return new DraftSet().find(id).orElseThrow();
    }

    private static Brief brief(String draftId) {
        return new Briefs().find(draft(draftId).brief()).orElseThrow();
    }
}
