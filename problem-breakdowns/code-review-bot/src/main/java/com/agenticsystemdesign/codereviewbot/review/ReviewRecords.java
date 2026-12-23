package com.agenticsystemdesign.codereviewbot.review;

import com.agenticsystemdesign.codereviewbot.AgentProperties;
import com.agenticsystemdesign.codereviewbot.findings.Finding;
import com.agenticsystemdesign.codereviewbot.findings.Finding.Evidence;
import com.agenticsystemdesign.codereviewbot.findings.Finding.Severity;
import com.agenticsystemdesign.codereviewbot.gateway.BudgetLedger;
import com.agenticsystemdesign.codereviewbot.gateway.Message;
import com.agenticsystemdesign.codereviewbot.gateway.Pot;
import com.agenticsystemdesign.codereviewbot.sandbox.ExperimentResult;
import com.agenticsystemdesign.codereviewbot.snapshot.ReviewScope;
import com.agenticsystemdesign.codereviewbot.verify.Verdict;
import java.util.List;
import java.util.Optional;
import java.util.TreeMap;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** The review's rows. Every write is keyed by the step that makes it: the first attempt's row stays. */
@Component
public class ReviewRecords {

    public record Review(ReviewScope scope, int number, String mode, String version, String status,
                         Outcome outcome) { }

    public record Checked(int seq, Finding finding, Verdict verdict, String reason, List<Evidence> evidence,
                          boolean reproduced) { }

    private static final TypeReference<List<Evidence>> EVIDENCE = new TypeReference<>() { };

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final JsonMapper json;
    private final BudgetLedger budgets;
    private final AgentProperties.Limits limits;

    ReviewRecords(JdbcClient jdbc, TransactionTemplate tx, JsonMapper json, BudgetLedger budgets,
                  AgentProperties properties) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.json = json;
        this.budgets = budgets;
        this.limits = properties.limits();
    }

    /** A new review with its two pots. Call it in a transaction with whatever makes it unique. */
    public void create(ReviewScope scope, int number, String requester, String mode, String version) {
        jdbc.sql("""
                        insert into reviews (id, repo, pr_number, requester, base_sha, head_sha, mode, version)
                        values (:i, :r, :n, :by, :b, :h, :m, :v)""")
                .param("i", scope.reviewId()).param("r", scope.repo()).param("n", number).param("by", requester)
                .param("b", scope.baseSha()).param("h", scope.headSha()).param("m", mode).param("v", version).update();
        budgets.open(scope.reviewId(), Pot.REVIEW, limits.reviewUsd(), limits.maxReviewerCalls());
        budgets.open(scope.reviewId(), Pot.VERIFICATION, limits.verificationUsd(), limits.maxVerifierCalls());
    }

    public Review review(String id) {
        return jdbc.sql("select * from reviews where id = :i").param("i", id)
                .query((rs, n) -> new Review(new ReviewScope(id, rs.getString("repo"), rs.getString("base_sha"),
                        rs.getString("head_sha")), rs.getInt("pr_number"), rs.getString("mode"),
                        rs.getString("version"),
                        rs.getString("status"),
                        rs.getString("outcome") == null ? null : Outcome.valueOf(rs.getString("outcome"))))
                .single();
    }

    void running(String id) {
        jdbc.sql("update reviews set status = 'RUNNING' where id = :i and status = 'QUEUED'").param("i", id).update();
    }

    void cutShort(String id, String why) {
        jdbc.sql("update reviews set cut_short = coalesce(cut_short, :w) where id = :i").param("w", why)
                .param("i", id).update();
    }

    // ── Conversations ────────────────────────────────────────────────────────

    TreeMap<Integer, Message> turns(String id, String author) {
        TreeMap<Integer, Message> turns = new TreeMap<>();
        jdbc.sql("select seq, body::text from turns where review_id = :i and author = :a")
                .param("i", id).param("a", author)
                .query((rs, n) -> turns.put(rs.getInt(1), json.readValue(rs.getString(2), Message.class))).list();
        return turns;
    }

    void turn(String id, String author, int seq, Message message) {
        jdbc.sql("insert into turns values (:i, :a, :s, :k, cast(:b as jsonb)) on conflict do nothing")
                .param("i", id).param("a", author).param("s", seq).param("k", message.kind().name())
                .param("b", json.writeValueAsString(message)).update();
    }

    // ── Findings and verdicts ────────────────────────────────────────────────

    void findings(String id, List<Finding> findings) {
        tx.executeWithoutResult(status -> {
            for (int seq = 1; seq <= findings.size(); seq++) {
                Finding f = findings.get(seq - 1);
                jdbc.sql("""
                                insert into findings values (:i, :s, :p, :l, :sev, :x, cast(:e as jsonb))
                                on conflict do nothing""")
                        .param("i", id).param("s", seq).param("p", f.path()).param("l", f.line())
                        .param("sev", f.severity().name()).param("x", f.explanation())
                        .param("e", json.writeValueAsString(f.evidence())).update();
            }
        });
    }

    void verdict(String id, int seq, Verdict verdict, String reason, List<Evidence> evidence) {
        jdbc.sql("insert into verdicts values (:i, :s, :v, :r, cast(:e as jsonb)) on conflict do nothing")
                .param("i", id).param("s", seq).param("v", verdict.name()).param("r", reason)
                .param("e", json.writeValueAsString(evidence)).update();
    }

    /** Findings in order, each with its verdict (null if it has none yet). */
    public List<Checked> checked(String id) {
        return jdbc.sql("""
                        select f.seq, f.path, f.line, f.severity, f.explanation, f.evidence::text as cited,
                               v.verdict, v.reason, v.evidence::text as deciding,
                               exists (select 1 from experiments x where x.review_id = f.review_id
                                       and x.finding_seq = f.seq and x.reproduced) as reproduced
                        from findings f left join verdicts v on v.review_id = f.review_id and v.finding_seq = f.seq
                        where f.review_id = :i order by f.seq""")
                .param("i", id)
                .query((rs, n) -> new Checked(rs.getInt("seq"), new Finding(rs.getString("path"), rs.getInt("line"),
                        Severity.valueOf(rs.getString("severity")), rs.getString("explanation"),
                        json.readValue(rs.getString("cited"), EVIDENCE)),
                        rs.getString("verdict") == null ? null : Verdict.valueOf(rs.getString("verdict")),
                        rs.getString("reason"), rs.getString("deciding") == null ? List.of()
                                : json.readValue(rs.getString("deciding"), EVIDENCE),
                        rs.getBoolean("reproduced")))
                .list();
    }

    int experiments(String id, int finding) {
        return jdbc.sql("select count(*) from experiments where review_id = :i and finding_seq = :s")
                .param("i", id).param("s", finding).query(Integer.class).single();
    }

    void experiment(String id, int finding, int step, String code, ExperimentResult result) {
        jdbc.sql("insert into experiments values (:i, :s, :n, :c, :b, :h, :bo, :ho) on conflict do nothing")
                .param("i", id).param("s", finding).param("n", step).param("c", code)
                .param("b", result.base().ended().name()).param("h", result.head().ended().name())
                .param("bo", result.base().output()).param("ho", result.head().output()).update();
    }

    // ── The end ──────────────────────────────────────────────────────────────

    public boolean published(String id) {
        return jdbc.sql("select exists (select 1 from publications where review_id = :i)").param("i", id)
                .query(Boolean.class).single();
    }

    /** What was posted and how the review ended, in one transaction. */
    public void publish(String id, long githubReviewId, Outcome outcome, List<Integer> posted) {
        tx.executeWithoutResult(status -> {
            jdbc.sql("insert into publications (review_id, github_review_id) values (:i, :g)").param("i", id)
                    .param("g", githubReviewId).update();
            posted.forEach(seq -> jdbc.sql("insert into posted_findings (review_id, finding_seq) values (:i, :s)")
                    .param("i", id).param("s", seq).update());
            finish(id, outcome);
        });
    }

    public void finish(String id, Outcome outcome) {
        jdbc.sql("update reviews set status = 'DONE', outcome = :o, finished_at = now() where id = :i and status <> 'DONE'")
                .param("o", outcome.name()).param("i", id).update();
    }
}
