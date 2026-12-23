package com.agenticsystemdesign.codereviewbot.review;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.codereviewbot.gateway.Role;
import com.agenticsystemdesign.codereviewbot.support.ReviewTestSupport;
import org.junit.jupiter.api.Test;

/** Replies that broke a review, or could have, when the module was reviewed. */
class AwkwardModelsTest extends ReviewTestSupport {

    @Test
    void anAbsurdLineNumberIsTheModelsMistakeNotACrash() throws Exception {
        int pull = openSeasonPull();
        model.on(Role.REVIEWER)
                .calls("report_findings", "{\"findings\":[" + finding("Everything.", SEASON, 10)
                        .replace("\"end_line\":10", "\"end_line\":2147483647") + "]}")
                .calls("report_findings", "{\"findings\":[]}");
        assertThat(outcomeOf(requestReview(pull))).isEqualTo("NO_BUGS");
        assertThat(model.received(Role.REVIEWER).get(1).text()).contains("you haven't read all of the lines");
    }

    @Test
    void oneVerifierThatBreaksDoesNotTakeTheOthersFindingsWithIt() throws Exception {
        int pull = openSeasonPull();
        reviewerSuspectsBothCallers();
        for (int attempt = 0; attempt < 2; attempt++) {
            model.on(Role.VERIFIER, "verifier/1").answers(request -> {
                throw new IllegalStateException("a bug in the harness");
            });
        }
        model.on(Role.VERIFIER, "verifier/2").answers(request -> {
            sleep(3_000);     // still working when the first one has failed for good
            return com.agenticsystemdesign.codereviewbot.gateway.ScriptedModel.toolCalls(model.call("give_verdict",
                    verdict("SUPPORTED", "Yes.", CALENDAR, 16)));
        });
        assertThat(outcomeOf(requestReview(pull))).isEqualTo("INCOMPLETE");
        assertThat(posted(pull)).singleElement().satisfies(r -> assertThat(github.comments(r.id())).hasSize(1));
    }

    @Test
    void theFirstOfTwoReportsInOneReplyIsTheReport() throws Exception {
        int pull = openSeasonPull();
        model.on(Role.REVIEWER).calls(model.call("report_findings", "{\"findings\":[]}"),
                model.call("report_findings", "{\"findings\":[" + finding("Second thoughts.", SEASON, 10) + "]}"));
        String review = requestReview(pull);
        assertThat(outcomeOf(review)).isEqualTo("NO_BUGS");
        assertThat(jdbc.sql("select count(*) from findings where review_id = :i").param("i", review)
                .query(Integer.class).single()).isZero();
    }

    @Test
    void whenGitHubRefusesTheInlineCommentsTheReviewSaysThemItself() throws Exception {
        int pull = openSeasonPull();
        reviewerSuspectsBothCallers();
        model.on(Role.VERIFIER, "verifier/1").calls("give_verdict", verdict("SUPPORTED", "Yes.", RENT, 19));
        model.on(Role.VERIFIER, "verifier/2").calls("give_verdict", verdict("DISPROVED", "No.", CALENDAR, 16));
        github.refuseCommentsOnce();
        assertThat(outcomeOf(requestReview(pull))).isEqualTo("FINDINGS");
        assertThat(posted(pull)).singleElement().satisfies(r ->
                assertThat(r.body()).contains(SEASON + ":10", "last day is no longer charged", "1 bug found"));
    }

    @Test
    void aChangedFileWhoseDiffHasNoLinesIsNamedNotSkipped() {
        var file = new com.agenticsystemdesign.codereviewbot.snapshot.PinnedSnapshot.ChangedFile("A.java", "MODIFY",
                new java.util.TreeSet<>(), "diff --git a/A.java b/A.java\nBinary files differ\n");
        assertThat(DiffView.of(java.util.List.of(file), 1000).leftOut()).containsExactly("A.java");
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
