package com.agenticsystemdesign.codereviewbot.publish;

import com.agenticsystemdesign.codereviewbot.AgentProperties;
import com.agenticsystemdesign.codereviewbot.github.GitHub;
import com.agenticsystemdesign.codereviewbot.github.GitHub.InlineComment;
import com.agenticsystemdesign.codereviewbot.review.Outcome;
import com.agenticsystemdesign.codereviewbot.review.PublishActivities;
import com.agenticsystemdesign.codereviewbot.review.ReviewRecords;
import com.agenticsystemdesign.codereviewbot.review.ReviewRecords.Checked;
import com.agenticsystemdesign.codereviewbot.review.ReviewRecords.Review;
import com.agenticsystemdesign.codereviewbot.verify.Verdict;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Posts a review.
 *
 * <p>Guarantee: a retry doesn't post twice. Everything goes out in one request, so it is all there or not at all, and
 * its body carries a marker. Every attempt first looks for that marker on the pull request: found, the earlier attempt
 * got through and only its answer was lost. GitHub has no idempotency key to do this for us, so one gap is left: a
 * first request that is still on its way when the second one looks.
 */
@Component
class PublishActivitiesImpl implements PublishActivities {

    private final ReviewRecords records;
    private final GitHub github;
    private final String bot;

    PublishActivitiesImpl(ReviewRecords records, GitHub github, AgentProperties properties) {
        this.records = records;
        this.github = github;
        this.bot = properties.github().botLogin();
    }

    @Override
    public Outcome publish(String reviewId, Outcome outcome) {
        Review review = records.review(reviewId);
        if (review.outcome() != null) {
            return review.outcome();
        }
        if (!"LIVE".equals(review.mode())) {
            records.finish(reviewId, outcome);   // a shadow or eval run only keeps its records
            return outcome;
        }
        String repo = review.scope().repo();
        List<Checked> checked = records.checked(reviewId);
        List<Checked> supported = checked.stream().filter(c -> c.verdict() == Verdict.SUPPORTED).toList();

        for (var posted : github.reviews(repo, review.number())) {
            var before = ReviewComment.postedOutcome(posted.body(), reviewId);
            if (posted.author().equals(bot) && before.isPresent()) {
                save(reviewId, posted.id(), before.get(), supported);
                return before.get();
            }
        }
        String head = review.scope().headSha();
        Outcome ending = github.pull(repo, review.number()).headSha().equals(head) ? outcome : Outcome.SUPERSEDED;
        List<Checked> comments = ending == Outcome.SUPERSEDED ? List.of() : supported;
        long unsettled = checked.stream().filter(c -> c.verdict() == Verdict.UNRESOLVED).count();
        String body = ReviewComment.body(reviewId, head, ending, comments.size(), unsettled);
        long id;
        try {
            id = github.createReview(repo, review.number(), head, body, comments.stream()
                    .map(c -> new InlineComment(c.finding().path(), c.finding().line(), ReviewComment.inline(c))).toList());
        } catch (GitHub.RefusedException e) {     // asking again won't help: say it all in the review's own text
            id = github.createReview(repo, review.number(), head, ReviewComment.withFindings(body, comments), List.of());
        }
        save(reviewId, id, ending, supported);
        return ending;
    }

    private void save(String reviewId, long githubId, Outcome outcome, List<Checked> supported) {
        records.publish(reviewId, githubId, outcome,
                outcome == Outcome.SUPERSEDED ? List.of() : supported.stream().map(Checked::seq).toList());
    }
}
