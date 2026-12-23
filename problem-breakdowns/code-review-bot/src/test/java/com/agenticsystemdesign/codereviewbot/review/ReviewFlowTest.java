package com.agenticsystemdesign.codereviewbot.review;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.codereviewbot.gateway.Role;
import com.agenticsystemdesign.codereviewbot.support.ReviewTestSupport;
import org.junit.jupiter.api.Test;

/** From a mention to the comments: investigate, try to disprove, post only what survives. */
class ReviewFlowTest extends ReviewTestSupport {

    @Test
    void theBugInTheCallerIsPostedAndTheFalseAlarmIsNot() throws Exception {
        int pull = openSeasonPull();
        reviewerSuspectsBothCallers();
        model.on(Role.VERIFIER, "verifier/1").calls("give_verdict",
                verdict("SUPPORTED", "DAYS.between leaves out its end, and end() is now the last day.", RENT, 19));
        model.on(Role.VERIFIER, "verifier/2")
                .calls("read_file", "{\"path\":\"" + CALENDAR + "\",\"start_line\":14,\"end_line\":22}")
                .calls("give_verdict", verdict("DISPROVED", "contains() was changed too, so each day counts once.", CALENDAR, 17));

        String review = requestReview(pull);

        assertThat(outcomeOf(review)).isEqualTo("FINDINGS");
        assertThat(posted(pull)).singleElement().satisfies(r -> {
            assertThat(r.commitId()).isEqualTo(github.pull(REPO, pull).headSha());
            assertThat(r.body()).contains("1 bug found");
            assertThat(github.comments(r.id())).singleElement().satisfies(c -> {
                assertThat(c.path()).isEqualTo(SEASON);
                assertThat(c.line()).isEqualTo(10);
                assertThat(c.body()).contains("last day is no longer charged", RENT + ":19");
            });
        });
        // the verifier starts clean: it gets the claim and the cited code, not how the reviewer got there
        assertThat(model.received(Role.VERIFIER).getFirst().text()).contains("claim| ").doesNotContain("find_references(");
        assertThat(model.received(Role.VERIFIER).getFirst().request().messages()).hasSize(2);
    }

    @Test
    void aReviewThatFindsNothingSaysSo() throws Exception {
        int pull = openSeasonPull();
        model.on(Role.REVIEWER).calls("report_findings", "{\"findings\":[]}");
        assertThat(outcomeOf(requestReview(pull))).isEqualTo("NO_BUGS");
        assertThat(posted(pull)).singleElement().satisfies(r -> assertThat(r.body()).contains("no bugs found"));
    }

    @Test
    void aReviewerThatNeverConcludesIsStoppedAndTheReviewSaysItIsIncomplete() throws Exception {
        int pull = openSeasonPull();
        for (int i = 0; i < 40; i++) {
            model.on(Role.REVIEWER).calls("list_files", "{}");
        }
        assertThat(outcomeOf(requestReview(pull))).isEqualTo("INCOMPLETE");
        assertThat(model.received(Role.REVIEWER)).hasSizeLessThanOrEqualTo(20);
        assertThat(posted(pull)).singleElement().satisfies(r ->
                assertThat(r.body()).contains("incomplete", "doesn't mean there are no bugs"));
    }

    @Test
    void aFindingOffTheDiffOrOnUnreadCodeGoesBackToTheModel() throws Exception {
        int pull = openSeasonPull();
        model.on(Role.REVIEWER)
                .calls("report_findings", "{\"findings\":[" + finding("Guesswork.", RENT, 19) + "]}")
                .calls("report_findings", "{\"findings\":[{\"evidence\":[],\"path\":\"" + RENT
                        + "\",\"line\":19,\"explanation\":\"x\",\"severity\":\"HIGH\"}]}")
                .calls("report_findings", "{\"findings\":[]}");
        assertThat(outcomeOf(requestReview(pull))).isEqualTo("NO_BUGS");
        assertThat(model.received(Role.REVIEWER).get(1).text()).contains("you haven't read all of the lines");
        assertThat(model.received(Role.REVIEWER).get(2).text()).contains("must be a file this pull request changes");
    }
}
