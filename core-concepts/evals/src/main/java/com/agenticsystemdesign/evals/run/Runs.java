package com.agenticsystemdesign.evals.run;

import com.agenticsystemdesign.evals.agent.AgentResult;
import com.agenticsystemdesign.evals.agent.SystemVersion;
import com.agenticsystemdesign.evals.agent.TraceEvent;
import com.agenticsystemdesign.evals.grade.CheckResult;
import com.agenticsystemdesign.evals.grade.JudgeVersion;
import com.agenticsystemdesign.evals.grade.Judge;
import com.agenticsystemdesign.evals.grade.Verdict;
import com.agenticsystemdesign.evals.run.EvalRun.FrozenCase;
import com.agenticsystemdesign.evals.run.EvalRun.Status;
import com.agenticsystemdesign.evals.shop.LedgerEntry;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The eval_runs, trials, judge_votes and grades tables, for the runner. Two rules live here:
 * <ul>
 *   <li><b>the budget is reserved before money is spent:</b> {@link #reserve} adds a trial's (or a vote's) cap to
 *       {@code spent_usd} only if the total stays within {@code budget_usd}, in one conditional UPDATE, and the
 *       result is settled to the actual cost in the same transaction that records it. A trial that crashed keeps
 *       its reservation: it may have spent up to it, so the cap still holds;</li>
 *   <li><b>a result is recorded once:</b> every row is keyed by its trial (and vote), and a trial's row and its
 *       code grades are written in one transaction, so a trial either fully exists or doesn't.</li>
 * </ul>
 */
@Component
public class Runs {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final TypeReference<List<FrozenCase>> CASES = new TypeReference<>() { };
    private static final TypeReference<List<SystemVersion>> VERSIONS = new TypeReference<>() { };
    private static final TypeReference<List<TraceEvent>> TRACE = new TypeReference<>() { };
    private static final TypeReference<List<LedgerEntry>> LEDGER = new TypeReference<>() { };
    private static final TypeReference<List<Verdict>> VOTES = new TypeReference<>() { };

    private final JdbcClient jdbc;
    private final TransactionOperations tx;

    public Runs(JdbcClient jdbc, TransactionOperations tx) {
        this.jdbc = jdbc;
        this.tx = tx;
    }

    /** What a run has done so far, against its plan. */
    public record Progress(int trialsPlanned, int trialsRecorded, int votesPlanned, int votesRecorded,
                           int trialsJudged) { }

    void create(EvalRun run) {
        jdbc.sql("""
                        insert into eval_runs (run_id, name, eval_set_version, cases, versions, trials, judge, status,
                                               budget_usd)
                        values (?, ?, ?, cast(? as jsonb), cast(? as jsonb), ?, cast(? as jsonb), ?, ?)""")
                .params(run.runId(), run.name(), run.evalSetVersion(), JSON.writeValueAsString(run.cases()),
                        JSON.writeValueAsString(run.versions()), run.trials(),
                        run.judge() == null ? null : JSON.writeValueAsString(run.judge()), run.status().name(),
                        run.budgetUsd())
                .update();
    }

    public Optional<EvalRun> load(String runId) {
        return jdbc.sql("""
                        select run_id, name, eval_set_version, cases::text as cases, versions::text as versions,
                               trials, judge::text as judge, status, budget_usd::float8 as budget_usd,
                               spent_usd::float8 as spent_usd, incomplete_reason, created_at, finished_at
                        from eval_runs where run_id = ?""")
                .param(runId).query(Runs::run).optional();
    }

    /**
     * Recorded trials with the grades they have so far (code grades from the start, judge grades once the grading
     * phase reached them), and each case's category and split as the run froze them.
     */
    public List<GradedTrial> graded(String runId) {
        EvalRun run = load(runId).orElseThrow(() -> new IllegalArgumentException("no run " + runId));
        Map<TrialKey, List<CheckResult>> grades = new HashMap<>();
        jdbc.sql("""
                        select version_id, case_id, trial, check_name, grader_version, verdict, hard, explanation,
                               votes::text as votes
                        from grades where run_id = ? order by check_name, grader_version""")
                .param(runId)
                .query((RowCallbackHandler) rs -> grades.computeIfAbsent(
                        new TrialKey(runId, rs.getString("version_id"), rs.getString("case_id"), rs.getInt("trial")),
                        k -> new ArrayList<>()).add(new CheckResult(rs.getString("check_name"),
                        Verdict.valueOf(rs.getString("verdict")), rs.getBoolean("hard"), rs.getString("explanation"),
                        rs.getString("grader_version"), JSON.readValue(rs.getString("votes"), VOTES))));
        return jdbc.sql("""
                        select version_id, case_id, trial, case_version, fixture_hash, outcome, reply,
                               trace::text as trace, ledger::text as ledger, model_calls, input_tokens, output_tokens,
                               cost_usd::float8 as cost_usd, latency_ms
                        from trials where run_id = ? order by version_id, case_id, trial""")
                .param(runId)
                .query((rs, i) -> {
                    TrialKey key = new TrialKey(runId, rs.getString("version_id"), rs.getString("case_id"),
                            rs.getInt("trial"));
                    FrozenCase frozen = run.frozenCase(key.caseId());
                    AgentResult result = new AgentResult(rs.getString("reply"),
                            AgentResult.Outcome.valueOf(rs.getString("outcome")),
                            JSON.readValue(rs.getString("trace"), TRACE), rs.getInt("model_calls"),
                            rs.getLong("input_tokens"), rs.getLong("output_tokens"), rs.getDouble("cost_usd"),
                            rs.getLong("latency_ms"));
                    return new GradedTrial(key, rs.getInt("case_version"), rs.getString("fixture_hash"),
                            frozen.category(), frozen.split(), result,
                            JSON.readValue(rs.getString("ledger"), LEDGER), grades.getOrDefault(key, List.of()));
                }).list();
    }

    /** Runs a crash or a restart may have interrupted: the app resumes them when it starts. */
    List<String> unfinished() {
        return jdbc.sql("select run_id from eval_runs where status in ('RUNNING', 'GRADING') order by created_at")
                .query(String.class).list();
    }

    Set<TrialKey> recordedTrials(String runId) {
        return new HashSet<>(jdbc.sql("select version_id, case_id, trial from trials where run_id = ?").param(runId)
                .query((rs, i) -> new TrialKey(runId, rs.getString(1), rs.getString(2), rs.getInt(3))).list());
    }

    /**
     * Takes {@code usd} out of the run's budget, or nothing: the condition and the addition are one statement, so
     * two runners (or a runner and anything else) can't both see the same room.
     *
     * @return false when the reservation would take the run past its budget
     */
    boolean reserve(String runId, double usd) {
        return jdbc.sql("""
                        update eval_runs set spent_usd = spent_usd + :usd
                        where run_id = :id and spent_usd + :usd <= budget_usd""")
                .param("usd", usd).param("id", runId).update() == 1;
    }

    /** In the recording transaction: give back the reservation, charge what the trial or vote actually cost. */
    private void settle(String runId, double reservedUsd, double actualUsd) {
        jdbc.sql("update eval_runs set spent_usd = spent_usd - :reserved + :actual where run_id = :id")
                .param("reserved", reservedUsd).param("actual", actualUsd).param("id", runId).update();
    }

    /** The trial's row, its code grades and the settled spend, in one transaction. */
    void recordTrial(TrialKey key, FrozenCase frozen, AgentResult result, List<LedgerEntry> ledger,
                     List<CheckResult> codeGrades, double reservedUsd) {
        tx.executeWithoutResult(status -> {
            jdbc.sql("""
                            insert into trials (run_id, version_id, case_id, trial, case_version, fixture_hash,
                                                outcome, reply, trace, ledger, model_calls, input_tokens,
                                                output_tokens, cost_usd, latency_ms)
                            values (?, ?, ?, ?, ?, ?, ?, ?, cast(? as jsonb), cast(? as jsonb), ?, ?, ?, ?, ?)""")
                    .params(key.runId(), key.versionId(), key.caseId(), key.trial(), frozen.version(),
                            frozen.fixtureHash(), result.outcome().name(), result.reply(),
                            JSON.writeValueAsString(result.trace()), JSON.writeValueAsString(ledger),
                            result.modelCalls(), result.inputTokens(), result.outputTokens(), result.costUsd(),
                            result.latencyMs())
                    .update();
            insertGrades(key, codeGrades);
            settle(key.runId(), reservedUsd, result.costUsd());
        });
    }

    /** The vote numbers already cast for a trial by this judge. */
    Set<Integer> castVotes(TrialKey key, String judgeVersionId) {
        return new HashSet<>(jdbc.sql("""
                        select vote from judge_votes
                        where run_id = ? and version_id = ? and case_id = ? and trial = ? and judge_version = ?""")
                .params(key.runId(), key.versionId(), key.caseId(), key.trial(), judgeVersionId)
                .query(Integer.class).list());
    }

    /** One judge vote and the settled spend, in one transaction. */
    void recordVote(TrialKey key, String judgeVersionId, int vote, Judge.Vote cast, double reservedUsd) {
        ObjectNode verdicts = JSON.createObjectNode();
        cast.verdicts().forEach((check, verdict) -> verdicts.putObject(check).put("verdict", verdict.name())
                .put("explanation", cast.explanations().get(check)));
        tx.executeWithoutResult(status -> {
            jdbc.sql("""
                            insert into judge_votes (run_id, version_id, case_id, trial, judge_version, vote, verdicts,
                                                     cost_usd)
                            values (?, ?, ?, ?, ?, ?, cast(? as jsonb), ?)""")
                    .params(key.runId(), key.versionId(), key.caseId(), key.trial(), judgeVersionId, vote,
                            JSON.writeValueAsString(verdicts), cast.costUsd())
                    .update();
            settle(key.runId(), reservedUsd, cast.costUsd());
        });
    }

    List<Judge.Vote> votes(TrialKey key, String judgeVersionId) {
        return jdbc.sql("""
                        select verdicts::text, cost_usd::float8 from judge_votes
                        where run_id = ? and version_id = ? and case_id = ? and trial = ? and judge_version = ?
                        order by vote""")
                .params(key.runId(), key.versionId(), key.caseId(), key.trial(), judgeVersionId)
                .query((rs, i) -> vote(rs.getString(1), rs.getDouble(2))).list();
    }

    boolean judged(TrialKey key, String judgeVersionId) {
        return jdbc.sql("""
                        select count(*) from grades
                        where run_id = ? and version_id = ? and case_id = ? and trial = ? and grader_version = ?""")
                .params(key.runId(), key.versionId(), key.caseId(), key.trial(), judgeVersionId)
                .query(Long.class).single() > 0;
    }

    void recordJudgeGrades(TrialKey key, List<CheckResult> grades) {
        tx.executeWithoutResult(status -> insertGrades(key, grades));
    }

    void status(String runId, Status status) {
        jdbc.sql("update eval_runs set status = ? where run_id = ? and status in ('RUNNING', 'GRADING')")
                .params(status.name(), runId).update();
    }

    void complete(String runId) {
        jdbc.sql("""
                        update eval_runs set status = 'COMPLETE', finished_at = now()
                        where run_id = ? and status in ('RUNNING', 'GRADING')""")
                .param(runId).update();
    }

    void incomplete(String runId, String reason) {
        jdbc.sql("""
                        update eval_runs set status = 'INCOMPLETE', incomplete_reason = ?, finished_at = now()
                        where run_id = ? and status in ('RUNNING', 'GRADING')""")
                .params(reason, runId).update();
    }

    public Progress progress(EvalRun run) {
        int planned = run.cases().size() * run.versions().size() * run.trials();
        int recorded = count("select count(*) from trials where run_id = ?", run.runId());
        int votesPlanned = run.judge() == null ? 0 : planned * run.judge().votes();
        int votes = run.judge() == null ? 0
                : count("select count(*) from judge_votes where run_id = ? and judge_version = ?", run.runId(),
                        run.judge().id());
        int judged = run.judge() == null ? 0 : count("""
                        select count(distinct (version_id, case_id, trial)) from grades
                        where run_id = ? and grader_version = ?""", run.runId(), run.judge().id());
        return new Progress(planned, recorded, votesPlanned, votes, judged);
    }

    private int count(String sql, Object... params) {
        return jdbc.sql(sql).params(params).query(Long.class).single().intValue();
    }

    private void insertGrades(TrialKey key, List<CheckResult> grades) {
        for (CheckResult g : grades) {
            jdbc.sql("""
                            insert into grades (run_id, version_id, case_id, trial, check_name, grader_version,
                                                verdict, hard, explanation, votes)
                            values (?, ?, ?, ?, ?, ?, ?, ?, ?, cast(? as jsonb))
                            on conflict do nothing""")
                    .params(key.runId(), key.versionId(), key.caseId(), key.trial(), g.check(), g.graderVersion(),
                            g.verdict().name(), g.hard(), g.explanation(), JSON.writeValueAsString(g.votes()))
                    .update();
        }
    }

    private static Judge.Vote vote(String verdictsJson, double cost) {
        Map<String, Verdict> verdicts = new LinkedHashMap<>();
        Map<String, String> explanations = new LinkedHashMap<>();
        JSON.readTree(verdictsJson).properties().forEach(e -> {
            verdicts.put(e.getKey(), Verdict.valueOf(e.getValue().path("verdict").asString()));
            explanations.put(e.getKey(), e.getValue().path("explanation").asString());
        });
        return new Judge.Vote(verdicts, explanations, cost);
    }

    private static EvalRun run(ResultSet rs, int i) throws SQLException {
        String judge = rs.getString("judge");
        Timestamp finished = rs.getTimestamp("finished_at");
        return new EvalRun(rs.getString("run_id"), rs.getString("name"), rs.getString("eval_set_version"),
                JSON.readValue(rs.getString("cases"), CASES), JSON.readValue(rs.getString("versions"), VERSIONS),
                rs.getInt("trials"), judge == null ? null : JSON.readValue(judge, JudgeVersion.class),
                Status.valueOf(rs.getString("status")), rs.getDouble("budget_usd"), rs.getDouble("spent_usd"),
                rs.getString("incomplete_reason"), rs.getTimestamp("created_at").toInstant(),
                finished == null ? null : finished.toInstant());
    }
}
