package com.agenticsystemdesign.incidentinvestigationagent.evals;

import com.agenticsystemdesign.incidentinvestigationagent.evals.ReplayGrader.Grade;
import com.agenticsystemdesign.incidentinvestigationagent.evals.ReplayGrader.Named;
import com.agenticsystemdesign.incidentinvestigationagent.evals.ReplayGrader.Outcome;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Eval runs and trials in Postgres, and what a finished investigation reported (the grader's input). */
@Component
public class EvalRecords {

    /** @param caseIds empty: every APPROVED case of the split */
    public record Run(String runId, List<String> versions, EvalCase.Split split, List<String> caseIds, int trials,
                      BigDecimal capUsd, Instant startedAt, Instant finishedAt, String stopped) { }

    /** One trial row; {@code grade} null until its investigation finished. */
    public record TrialRow(String version, String caseId, int trial, String investigationId, String label,
                           String named, Grade grade, Long firstUpdateMs, Long reportMs, BigDecimal costUsd,
                           Integer modelCalls, boolean knownCause) { }

    private final JdbcClient jdbc;

    EvalRecords(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void insertRun(Run r) {
        jdbc.sql("""
                        insert into eval_runs (run_id, version, split, case_ids, trials, cap_usd)
                        values (:id, :versions, :split, :cases, :trials, :cap)""")
                .param("id", r.runId()).param("versions", String.join(",", r.versions()))
                .param("split", r.split() == null ? null : r.split().name())
                .param("cases", r.caseIds().isEmpty() ? null : String.join(",", r.caseIds()))
                .param("trials", r.trials()).param("cap", r.capUsd()).update();
    }

    public Optional<Run> run(String runId) {
        return jdbc.sql("""
                        select run_id, version, split, case_ids, trials, cap_usd, started_at, finished_at, stopped
                        from eval_runs where run_id = :id""")
                .param("id", runId)
                .query((rs, n) -> new Run(rs.getString(1), List.of(rs.getString(2).split(",")),
                        rs.getString(3) == null ? null : EvalCase.Split.valueOf(rs.getString(3)),
                        rs.getString(4) == null ? List.of() : List.of(rs.getString(4).split(",")), rs.getInt(5),
                        rs.getBigDecimal(6), rs.getTimestamp(7).toInstant(), instant(rs.getTimestamp(8)),
                        rs.getString(9)))
                .optional();
    }

    public List<String> unfinishedRuns() {
        return jdbc.sql("select run_id from eval_runs where finished_at is null order by started_at")
                .query(String.class).list();
    }

    /** Whether a run started before this one hasn't finished (runs go one at a time, in the order started). */
    public boolean earlierRunUnfinished(String runId) {
        return jdbc.sql("""
                        select exists (select 1 from eval_runs e join eval_runs me on me.run_id = :id
                                       where e.finished_at is null
                                         and (e.started_at, e.run_id) < (me.started_at, me.run_id))""")
                .param("id", runId).query(Boolean.class).single();
    }

    public void finishRun(String runId, String stopped) {
        jdbc.sql("update eval_runs set finished_at = now(), stopped = :s where run_id = :id")
                .param("id", runId).param("s", stopped).update();
    }

    /** Model spend of the run's investigations so far: spent plus reserved, shadow prices included. */
    public BigDecimal spent(String runId) {
        return jdbc.sql("""
                        select coalesce(sum(b.spent_usd + b.reserved_usd), 0) from eval_trials t
                        join budgets b on b.investigation_id = t.investigation_id where t.run_id = :id""")
                .param("id", runId).query(BigDecimal.class).single();
    }

    public void insertTrial(String runId, String version, String caseId, int trial, String investigationId) {
        jdbc.sql("""
                        insert into eval_trials (run_id, version, case_id, trial, investigation_id)
                        values (:r, :v, :c, :t, :i)""")
                .param("r", runId).param("v", version).param("c", caseId).param("t", trial)
                .param("i", investigationId).update();
    }

    /** The investigation of a trial already begun, if it was. */
    public Optional<String> trialInvestigation(String runId, String version, String caseId, int trial) {
        return jdbc.sql("""
                        select investigation_id from eval_trials
                        where run_id = :r and version = :v and case_id = :c and trial = :t""")
                .param("r", runId).param("v", version).param("c", caseId).param("t", trial)
                .query(String.class).optional();
    }

    public List<TrialRow> trials(String runId) {
        return jdbc.sql("""
                        select t.version, t.case_id, t.trial, t.investigation_id, t.label, t.named, t.correct,
                               t.partial, t.first_update_ms, t.report_ms, t.cost_usd, t.model_calls,
                               not c.expected_unresolvable
                        from eval_trials t join eval_cases c on c.case_id = t.case_id
                        where t.run_id = :r order by t.version, t.case_id, t.trial""")
                .param("r", runId)
                .query((rs, n) -> {
                    boolean graded = rs.getObject(7) != null;
                    String label = rs.getString(5);
                    boolean named = rs.getString(6) != null;
                    return new TrialRow(rs.getString(1), rs.getString(2), rs.getInt(3), rs.getString(4), label,
                            rs.getString(6), graded ? new Grade(named, named && "LIKELY".equals(label),
                            rs.getBoolean(7), rs.getBoolean(8)) : null, (Long) rs.getObject(9),
                            (Long) rs.getObject(10), rs.getBigDecimal(11), (Integer) rs.getObject(12),
                            rs.getBoolean(13));
                }).list();
    }

    /** What the report named, its label, and what was ruled out on the way. */
    public Outcome outcome(String investigationId) {
        var report = jdbc.sql("""
                        select r.label, p.cause_kind, p.service, p.change_id from reports r
                        left join proposals p on p.investigation_id = r.investigation_id and p.seq = r.proposal_seq
                        where r.investigation_id = :i""")
                .param("i", investigationId)
                .query((rs, n) -> new Outcome(rs.getString(1), rs.getString(2) == null ? null
                        : new Named(rs.getString(2), rs.getString(3), rs.getString(4)), List.of()))
                .optional().orElse(new Outcome(null, null, List.of()));
        List<String> ruledOut = jdbc.sql("""
                        select statement from findings where investigation_id = :i and kind = 'RULED_OUT'""")
                .param("i", investigationId).query(String.class).list();
        return new Outcome(report.label(), report.named(), ruledOut);
    }

    /**
     * Grades a finished trial and saves the grade, with the time to the first posted update and to the report (from
     * the investigation's creation) and what its model calls cost (shadow prices included).
     */
    public TrialRow grade(String runId, EvalCase c, String version, int trial, String investigationId) {
        Outcome outcome = outcome(investigationId);
        Grade grade = ReplayGrader.grade(c.expected(), outcome);
        TrialRow row = jdbc.sql("""
                        select (select (extract(epoch from (min(u.posted_at) - i.created_at)) * 1000)::bigint
                                from updates u where u.investigation_id = i.id and u.kind = 'INITIAL'),
                               (select (extract(epoch from (r.created_at - i.created_at)) * 1000)::bigint
                                from reports r where r.investigation_id = i.id),
                               b.spent_usd, b.model_calls
                        from investigations i join budgets b on b.investigation_id = i.id where i.id = :i""")
                .param("i", investigationId)
                .query((rs, n) -> new TrialRow(version, c.caseId(), trial, investigationId, outcome.label(),
                        grade.named() ? outcome.named().toString() : null, grade, (Long) rs.getObject(1),
                        (Long) rs.getObject(2), rs.getBigDecimal(3), rs.getInt(4), !c.expectedUnresolvable()))
                .single();
        jdbc.sql("""
                        update eval_trials set label = :label, named = :named, correct = :correct, partial = :partial,
                               first_update_ms = :first, report_ms = :report, cost_usd = :cost, model_calls = :calls
                        where run_id = :r and version = :v and case_id = :c and trial = :t""")
                .param("label", row.label()).param("named", row.named()).param("correct", grade.correct())
                .param("partial", grade.partial()).param("first", row.firstUpdateMs())
                .param("report", row.reportMs()).param("cost", row.costUsd()).param("calls", row.modelCalls())
                .param("r", runId).param("v", version).param("c", c.caseId()).param("t", trial).update();
        return row;
    }

    private static Instant instant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
