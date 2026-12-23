package com.agenticsystemdesign.codereviewbot.evals;

import com.agenticsystemdesign.codereviewbot.AgentProperties;
import com.agenticsystemdesign.codereviewbot.review.Outcome;
import com.agenticsystemdesign.codereviewbot.review.ReviewRecords;
import com.agenticsystemdesign.codereviewbot.snapshot.ReviewScope;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
class EvalActivitiesImpl implements EvalActivities {

    private record Run(String split, String[] versions, int trials, BigDecimal cap) { }

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final Benchmark benchmark;
    private final ReviewRecords reviews;
    private final BigDecimal reviewCap;

    EvalActivitiesImpl(JdbcClient jdbc, TransactionTemplate tx, Benchmark benchmark, ReviewRecords reviews,
                       AgentProperties properties) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.benchmark = benchmark;
        this.reviews = reviews;
        this.reviewCap = properties.limits().budgetUsd();
    }

    @Override
    public List<String> nextTrials(String runId, int atMost) {
        List<String> next = new ArrayList<>(jdbc.sql("""
                        select t.review_id from eval_trials t join reviews r on r.id = t.review_id
                        where t.run_id = :r and r.status <> 'DONE' order by t.review_id""")
                .param("r", runId).query(String.class).list());
        if (!next.isEmpty()) {
            return next;
        }
        Run run = jdbc.sql("select split, versions, trials, cap_usd from eval_runs where id = :r").param("r", runId)
                .query((rs, n) -> new Run(rs.getString(1), (String[]) rs.getArray(2).getArray(), rs.getInt(3),
                        rs.getBigDecimal(4))).single();
        BigDecimal left = run.cap().subtract(jdbc.sql("""
                        select coalesce(sum(b.spent_usd), 0) from budgets b join eval_trials t on t.review_id = b.review_id
                        where t.run_id = :r""").param("r", runId).query(BigDecimal.class).single());
        List<BenchmarkCase> cases = benchmark.cases(run.split());
        for (int trial = 1; trial <= run.trials(); trial++) {
            for (BenchmarkCase one : cases) {
                for (String version : run.versions()) {
                    if (next.size() == atMost) {
                        return next;
                    }
                    if (made(runId, version, one.id(), trial)) {
                        continue;
                    }
                    if (left.compareTo(reviewCap) < 0) {     // every trial that starts can afford its own cap
                        if (!next.isEmpty()) {
                            return next;                     // a smaller batch: most reviews cost far less than their cap
                        }
                        jdbc.sql("update eval_runs set stopped = 'the next review might pass the run''s cap' where id = :r")
                                .param("r", runId).update();
                        return next;
                    }
                    left = left.subtract(reviewCap);
                    next.add(make(runId, version, one, trial));
                }
            }
        }
        return next;
    }

    private String make(String runId, String version, BenchmarkCase one, int trial) {
        String review = String.join("-", runId, version.replace('+', '-'), one.id(), String.valueOf(trial));
        tx.executeWithoutResult(status -> {
            reviews.create(new ReviewScope(review, one.repo(), one.baseSha(), one.headSha()), 0, "benchmark",
                    "EVAL", version);
            jdbc.sql("insert into eval_trials values (:r, :v, :c, :t, :i)").param("r", runId).param("v", version)
                    .param("c", one.id()).param("t", trial).param("i", review).update();
        });
        return review;
    }

    private boolean made(String runId, String version, String caseId, int trial) {
        return jdbc.sql("""
                        select exists (select 1 from eval_trials
                                       where run_id = :r and version = :v and case_id = :c and trial = :t)""")
                .param("r", runId).param("v", version).param("c", caseId).param("t", trial)
                .query(Boolean.class).single();
    }

    @Override
    public void giveUp(String reviewId) {
        reviews.finish(reviewId, Outcome.INCOMPLETE);
    }

    @Override
    public void finish(String runId) {
        jdbc.sql("update eval_runs set status = 'DONE' where id = :r").param("r", runId).update();
    }
}
