package com.agenticsystemdesign.codereviewbot.feedback;

import com.agenticsystemdesign.codereviewbot.findings.Finding;
import com.agenticsystemdesign.codereviewbot.review.ReviewRecords;
import com.agenticsystemdesign.codereviewbot.review.ReviewRecords.Checked;
import java.util.List;
import java.util.Set;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * What production teaches the benchmark.
 *
 * <p>Guarantee: a developer's word is a lead, not an answer. "Wrong" makes a candidate, and "won't fix" doesn't even do
 * that, since a bug nobody will fix is still a bug. A candidate becomes a case only when a second person approves it.
 * Feedback can only be about comments that were posted, so what the bot missed comes from audits of whole reviews.
 */
@Component
public class Learning {

    public enum Says { USEFUL, WRONG, WONT_FIX }

    public record Candidate(long id, String reviewId, String kind, String path, String note, String reportedBy,
                            String status) { }

    public record ToAudit(String reviewId, int number, String outcome, int posted) { }

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final ReviewRecords reviews;

    Learning(JdbcClient jdbc, TransactionTemplate tx, ReviewRecords reviews) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.reviews = reviews;
    }

    public void feedback(String reviewId, int finding, String login, Says says, String note) {
        tx.executeWithoutResult(status -> {
            jdbc.sql("insert into feedback (review_id, finding_seq, login, says, note) values (:r, :f, :l, :s, :n)")
                    .param("r", reviewId).param("f", finding).param("l", login).param("s", says.name())
                    .param("n", note).update();
            if (says == Says.WRONG) {
                Finding claim = reviews.checked(reviewId).stream().filter(c -> c.seq() == finding)
                        .map(Checked::finding).findFirst().orElseThrow();
                candidate(reviewId, "FALSE_ALARM", claim.path(),
                        claim.evidence().stream().map(Finding.Evidence::path).distinct().toList(), note, login);
            }
        });
    }

    /** Posted reviews nobody has audited, picked at random: a silent one is as likely as any. */
    public List<ToAudit> sample(int count) {
        return jdbc.sql("""
                        select r.id as review_id, r.pr_number as number, r.outcome,
                               (select count(*) from posted_findings f where f.review_id = r.id) as posted
                        from publications p join reviews r on r.id = p.review_id
                        where r.outcome <> 'SUPERSEDED' and not exists (select 1 from audits a where a.review_id = r.id)
                        order by random() limit :n""")
                .param("n", count).query(ToAudit.class).list();
    }

    /** An engineer read the whole pull request. {@code missedIn} is null if the bot missed nothing. */
    public void audit(String reviewId, String by, String missedIn, List<String> showsIn, String note) {
        tx.executeWithoutResult(status -> {
            jdbc.sql("insert into audits (review_id, audited_by, missed) values (:r, :b, :m)").param("r", reviewId)
                    .param("b", by).param("m", missedIn != null).update();
            if (missedIn != null) {
                candidate(reviewId, "MISSED_BUG", missedIn, showsIn, note, by);
            }
        });
    }

    /** @throws DataIntegrityViolationException if {@code by} reported it: someone else has to look */
    public void decide(long candidate, boolean approve, String by) {
        jdbc.sql("""
                        update candidate_cases set status = :s, decided_by = :b
                        where id = :i and status = 'CANDIDATE'""")
                .param("s", approve ? "APPROVED" : "REJECTED").param("b", by).param("i", candidate).update();
    }

    public List<Candidate> candidates() {
        return jdbc.sql("select id, review_id, kind, path, note, reported_by, status from candidate_cases order by id")
                .query(Candidate.class).list();
    }

    private void candidate(String reviewId, String kind, String path, List<String> showsIn, String note, String by) {
        jdbc.sql("""
                        insert into candidate_cases (review_id, kind, path, shows_in, note, reported_by)
                        values (:r, :k, :p, :s, :n, :b) on conflict do nothing""")
                .param("r", reviewId).param("k", kind).param("p", path)
                .param("s", Set.copyOf(showsIn).toArray(String[]::new)).param("n", note).param("b", by).update();
    }
}
