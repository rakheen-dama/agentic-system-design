package com.agenticsystemdesign.codereviewbot.intake;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.codereviewbot.support.ReviewTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** A mention becomes one review, and a review that was accepted is never lost. */
class ReviewRequestTest extends ReviewTestSupport {

    @Autowired ReviewRequests requests;

    @Test
    void aRedeliveredMentionIsStillOneReview() throws Exception {
        int pull = openSeasonPull();
        var first = comment(pull, "priya", "@review-bot please review", "delivery-1");
        var again = comment(pull, "priya", "@review-bot please review", "delivery-1");

        assertThat(first.getStatus()).isEqualTo(202);
        assertThat(idIn(again)).isEqualTo(idIn(first));
        outcomeOf(idIn(first));
        assertThat(posted(pull)).hasSize(1);
    }

    @Test
    void onlySomeoneWhoCanWriteToTheRepositoryCanAskAndOnlyGitHubCanDeliver() throws Exception {
        int pull = openSeasonPull();
        assertThat(comment(pull, "visitor", "@review-bot review", "d-visitor").getContentAsString()).contains("ignored");
        assertThat(comment(pull, "priya", "thanks, @review-bot-fan", "d-other").getContentAsString()).contains("ignored");
        assertThat(comment(pull, "review-bot", "@review-bot review", "d-self").getContentAsString()).contains("ignored");
        assertThat(deliver(pull, "priya", "@review-bot review", "d-forged", "sha256=00").getStatus()).isEqualTo(401);
        assertThat(jdbc.sql("select count(*) from reviews where pr_number = :n").param("n", pull)
                .query(Integer.class).single()).isZero();
    }

    @Test
    void aReviewSavedJustBeforeACrashIsStartedByTheSweep() throws Exception {
        int pull = openSeasonPull();
        String head = github.pull(REPO, pull).headSha();
        // the row was committed; the process died before it could start the workflow
        jdbc.sql("""
                        insert into reviews (id, repo, pr_number, requester, base_sha, head_sha, version, created_at)
                        values ('rev-orphan', :r, :n, 'priya', :b, :h, 'scripted', now() - interval '1 minute')""")
                .param("r", REPO).param("n", pull).param("b", lane.baseSha()).param("h", head).update();

        requests.startWaiting();

        assertThat(outcomeOf("rev-orphan")).isEqualTo("INCOMPLETE");   // it has no budget, and says so
        assertThat(posted(pull)).singleElement().satisfies(r -> assertThat(r.body()).contains("incomplete"));
    }
}
