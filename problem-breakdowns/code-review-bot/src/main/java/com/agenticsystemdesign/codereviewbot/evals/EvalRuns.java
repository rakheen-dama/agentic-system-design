package com.agenticsystemdesign.codereviewbot.evals;

import com.agenticsystemdesign.codereviewbot.AgentProperties;
import com.agenticsystemdesign.codereviewbot.evals.Grader.Grade;
import com.agenticsystemdesign.codereviewbot.gateway.ModelGateway;
import com.agenticsystemdesign.codereviewbot.review.ReviewRecords;
import com.agenticsystemdesign.codereviewbot.review.ReviewRecords.Checked;
import com.agenticsystemdesign.codereviewbot.review.ReviewVersion;
import com.agenticsystemdesign.codereviewbot.review.ReviewWorkflow;
import com.agenticsystemdesign.codereviewbot.verify.Verdict;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Starts benchmark runs and reports them. Every trial is scored twice, on what the reviewer proposed and on what was
 * left after verification: the same reviews show what the verifier removes, false alarms and real bugs alike.
 */
@Component
public class EvalRuns {

    /**
     * How the findings of one stage did.
     *
     * @param recall         trials with a known bug in which it was found
     * @param precision      findings known to be right, of all; one that nobody has judged counts as wrong here
     * @param bestPrecision  the same if every unjudged finding turned out right
     * @param quietWhenClean finished trials without a bug in which nothing was said
     */
    public record Score(Share recall, Share precision, Share bestPrecision, Share quietWhenClean) { }

    public record VersionReport(String version, int trials, int incomplete, Score reviewerAlone, Score afterVerification,
                                double meanCostUsd, double totalCostUsd, double meanSeconds, double maxSeconds) { }

    public record Unjudged(String reviewId, int finding, String caseId, String verdict, String path, int line,
                           String explanation) { }

    public record Report(String runId, String status, String stopped, String split, List<VersionReport> versions,
                         List<Unjudged> needsAPerson) { }

    private record Trial(String version, String caseId, String reviewId, String outcome, double seconds, double cost) { }

    private final JdbcClient jdbc;
    private final WorkflowClient temporal;
    private final Benchmark benchmark;
    private final ReviewRecords reviews;
    private final ModelGateway gateway;
    private final AgentProperties properties;

    EvalRuns(JdbcClient jdbc, WorkflowClient temporal, Benchmark benchmark, ReviewRecords reviews,
             ModelGateway gateway, AgentProperties properties) {
        this.jdbc = jdbc;
        this.temporal = temporal;
        this.benchmark = benchmark;
        this.reviews = reviews;
        this.gateway = gateway;
        this.properties = properties;
    }

    public String start(String split, List<String> versions, int trials, BigDecimal capUsd) {
        versions.forEach(v -> gateway.requireProfile(ReviewVersion.profile(v)));
        BigDecimal cap = capUsd.min(properties.evals().maxRunUsd());
        String id = "eval-" + UUID.randomUUID().toString().substring(0, 8);
        jdbc.sql("insert into eval_runs (id, split, versions, trials, cap_usd) values (:i, :s, :v, :t, :c)")
                .param("i", id).param("s", split).param("v", versions.toArray(String[]::new)).param("t", trials)
                .param("c", cap).update();
        // a local model answers one call at a time: side by side, trials would only wait and time out
        boolean local = versions.stream().anyMatch(v -> v.startsWith("all-local"));
        EvalWorkflow workflow = temporal.newWorkflowStub(EvalWorkflow.class, WorkflowOptions.newBuilder()
                .setTaskQueue(ReviewWorkflow.TASK_QUEUE).setWorkflowId(id).build());
        WorkflowClient.start(workflow::run, id, local ? 1 : properties.evals().parallel(),
                ReviewWorkflow.Limits.of(properties.limits()));
        return id;
    }

    /** A person's word on a finding the answers didn't foresee. */
    public void judge(String reviewId, int finding, boolean realBug, String by, String note) {
        jdbc.sql("""
                        insert into judgments (review_id, finding_seq, real_bug, judged_by, note)
                        values (:r, :f, :b, :by, :n)""")
                .param("r", reviewId).param("f", finding).param("b", realBug).param("by", by).param("n", note).update();
    }

    public Report report(String runId) {
        var run = jdbc.sql("select split, status, stopped, versions from eval_runs where id = :r").param("r", runId)
                .query((rs, n) -> new Report(runId, rs.getString("status"), rs.getString("stopped"),
                        rs.getString("split"), List.of((String[]) rs.getArray("versions").getArray()).stream()
                                .map(v -> new VersionReport(v, 0, 0, null, null, 0, 0, 0, 0)).toList(), List.of()))
                .single();
        Map<String, BenchmarkCase> answers = new HashMap<>();
        benchmark.cases(run.split()).forEach(c -> answers.put(c.id(), c));
        List<Unjudged> unjudged = new ArrayList<>();
        List<VersionReport> versions = run.versions().stream()
                .map(v -> report(v.version(), trials(runId, v.version()), answers, unjudged)).toList();
        return new Report(runId, run.status(), run.stopped(), run.split(), versions, unjudged);
    }

    private VersionReport report(String version, List<Trial> trials, Map<String, BenchmarkCase> answers,
                                 List<Unjudged> unjudged) {
        var proposed = new Tally();
        var kept = new Tally();
        for (Trial trial : trials) {
            BenchmarkCase answer = answers.get(trial.caseId());
            Map<Integer, Boolean> judged = judgments(trial.reviewId());
            List<Checked> findings = reviews.checked(trial.reviewId());
            boolean finished = !"INCOMPLETE".equals(trial.outcome());
            proposed.add(answer, finished, findings, judged);
            kept.add(answer, finished, findings.stream().filter(c -> c.verdict() == Verdict.SUPPORTED).toList(), judged);
            findings.stream().filter(c -> Grader.grade(answer, c.finding(), judged.get(c.seq())) == Grade.NEEDS_A_PERSON)
                    .forEach(c -> unjudged.add(new Unjudged(trial.reviewId(), c.seq(), trial.caseId(),
                            String.valueOf(c.verdict()), c.finding().path(), c.finding().line(),
                            c.finding().explanation())));
        }
        double cost = trials.stream().mapToDouble(Trial::cost).sum();
        return new VersionReport(version, trials.size(),
                (int) trials.stream().filter(t -> "INCOMPLETE".equals(t.outcome())).count(), proposed.score(),
                kept.score(), trials.isEmpty() ? 0 : cost / trials.size(), cost,
                trials.stream().mapToDouble(Trial::seconds).average().orElse(0),
                trials.stream().mapToDouble(Trial::seconds).max().orElse(0));
    }

    private List<Trial> trials(String runId, String version) {
        return jdbc.sql("""
                        select t.version, t.case_id, t.review_id, r.outcome,
                               extract(epoch from r.finished_at - r.created_at)::float8 as seconds,
                               (select sum(spent_usd) from budgets b where b.review_id = r.id)::float8 as cost
                        from eval_trials t join reviews r on r.id = t.review_id
                        where t.run_id = :r and t.version = :v and r.status = 'DONE' order by t.case_id, t.trial""")
                .param("r", runId).param("v", version).query(Trial.class).list();
    }

    private Map<Integer, Boolean> judgments(String reviewId) {
        Map<Integer, Boolean> judged = new HashMap<>();
        jdbc.sql("select finding_seq, real_bug from judgments where review_id = :r").param("r", reviewId)
                .query((rs, n) -> judged.put(rs.getInt(1), rs.getBoolean(2))).list();
        return judged;
    }

    /** One stage's counts over a version's trials. */
    private static final class Tally {

        private int withBug;
        private int found;
        private int clean;
        private int quiet;
        private int all;
        private int real;
        private int open;

        void add(BenchmarkCase answer, boolean finished, List<Checked> findings, Map<Integer, Boolean> judged) {
            if (answer.bug() != null) {
                withBug++;
                found += findings.stream().anyMatch(c -> Grader.finds(answer, c.finding(), judged.get(c.seq()))) ? 1 : 0;
            } else {
                clean++;
                quiet += finished && findings.isEmpty() ? 1 : 0;   // silence from a review that was cut short is no answer
            }
            for (Checked c : findings) {
                Grade grade = Grader.grade(answer, c.finding(), judged.get(c.seq()));
                all++;
                real += grade == Grade.REAL ? 1 : 0;
                open += grade == Grade.NEEDS_A_PERSON ? 1 : 0;
            }
        }

        Score score() {
            return new Score(new Share(found, withBug), new Share(real, all), new Share(real + open, all),
                    new Share(quiet, clean));
        }
    }
}
