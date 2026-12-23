package com.agenticsystemdesign.codereviewbot.github;

import com.agenticsystemdesign.codereviewbot.AgentProperties;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** GitHub, in a few tables. It can take a review and lose the answer, as any network call can. */
@Component
public class FakeGitHub implements GitHub {

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final String bot;
    private final AtomicBoolean loseNextAnswer = new AtomicBoolean();
    private final AtomicBoolean refuseComments = new AtomicBoolean();
    private final AtomicInteger refusals = new AtomicInteger();

    FakeGitHub(JdbcClient jdbc, TransactionTemplate tx, AgentProperties properties) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.bot = properties.github().botLogin();
    }

    @Override
    public Pull pull(String repo, int number) {
        return jdbc.sql("select number, title, author, base_sha, head_sha from github.pulls where repo = :r and number = :n")
                .param("r", repo).param("n", number).query(Pull.class).optional()
                .orElseThrow(() -> new IllegalArgumentException("404: no such pull request"));
    }

    @Override
    public String permission(String repo, String login) {
        return jdbc.sql("select permission from github.collaborators where repo = :r and login = :l")
                .param("r", repo).param("l", login).query(String.class).optional().orElse("none");
    }

    @Override
    public List<PostedReview> reviews(String repo, int number) {
        return jdbc.sql("select id, author, commit_id, body from github.pull_reviews where repo = :r and number = :n order by id")
                .param("r", repo).param("n", number).query(PostedReview.class).list();
    }

    @Override
    public long createReview(String repo, int number, String commitId, String body, List<InlineComment> comments) {
        if (refusals.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
            throw new NoAnswerException("connection refused");
        }
        if (!comments.isEmpty() && refuseComments.getAndSet(false)) {
            throw new RefusedException("422: line must be part of the diff");
        }
        long id = tx.execute(status -> {
            long review = jdbc.sql("""
                            insert into github.pull_reviews (repo, number, author, commit_id, body)
                            values (:r, :n, :a, :c, :b) returning id""")
                    .param("r", repo).param("n", number).param("a", bot).param("c", commitId).param("b", body)
                    .query(Long.class).single();
            comments.forEach(c -> jdbc.sql("""
                            insert into github.review_comments (pull_review_id, path, line, body)
                            values (:i, :p, :l, :b)""")
                    .param("i", review).param("p", c.path()).param("l", c.line()).param("b", c.body()).update());
            return review;
        });
        if (loseNextAnswer.getAndSet(false)) {
            throw new NoAnswerException("connection reset after the request was sent");
        }
        return id;
    }

    // ── What people do on GitHub (the demo and the tests) ────────────────────

    public void addCollaborator(String repo, String login, String permission) {
        jdbc.sql("insert into github.collaborators values (:r, :l, :p) on conflict do nothing")
                .param("r", repo).param("l", login).param("p", permission).update();
    }

    public void openPull(String repo, int number, String title, String author, String baseSha, String headSha) {
        jdbc.sql("insert into github.pulls values (:r, :n, :t, :a, :b, :h) on conflict do nothing")
                .param("r", repo).param("n", number).param("t", title).param("a", author).param("b", baseSha)
                .param("h", headSha).update();
    }

    public void push(String repo, int number, String headSha) {
        jdbc.sql("update github.pulls set head_sha = :h where repo = :r and number = :n")
                .param("h", headSha).param("r", repo).param("n", number).update();
    }

    public List<InlineComment> comments(long reviewId) {
        return jdbc.sql("select path, line, body from github.review_comments where pull_review_id = :i order by id")
                .param("i", reviewId).query(InlineComment.class).list();
    }

    /** The next {@code times} reviews are turned away before GitHub sees them. */
    public void refuseNext(int times) {
        refusals.set(times);
    }

    /** The next review with inline comments is refused for good. */
    public void refuseCommentsOnce() {
        refuseComments.set(true);
    }

    /** The next review is accepted and saved, but its answer never arrives. */
    public void loseNextAnswer() {
        loseNextAnswer.set(true);
    }
}
