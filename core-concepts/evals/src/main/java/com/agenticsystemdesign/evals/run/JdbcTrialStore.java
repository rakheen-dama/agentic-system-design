package com.agenticsystemdesign.evals.run;

import com.agenticsystemdesign.evals.agent.AgentResult;
import com.agenticsystemdesign.evals.agent.TraceEvent;
import com.agenticsystemdesign.evals.grade.CheckResult;
import com.agenticsystemdesign.evals.grade.Verdict;
import com.agenticsystemdesign.evals.run.EvalRun.FrozenCase;
import com.agenticsystemdesign.evals.shop.LedgerEntry;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Recorded trials with the grades they have so far (code grades from the start, judge grades once the run's
 * grading phase reached them), and each case's category and split as the run froze them.
 */
@Component
public class JdbcTrialStore implements TrialStore {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final TypeReference<List<TraceEvent>> TRACE = new TypeReference<>() { };
    private static final TypeReference<List<LedgerEntry>> LEDGER = new TypeReference<>() { };
    private static final TypeReference<List<Verdict>> VOTES = new TypeReference<>() { };

    private final JdbcClient jdbc;
    private final Runs runs;

    public JdbcTrialStore(JdbcClient jdbc, Runs runs) {
        this.jdbc = jdbc;
        this.runs = runs;
    }

    @Override
    public List<GradedTrial> graded(String runId) {
        EvalRun run = runs.load(runId).orElseThrow(() -> new IllegalArgumentException("no run " + runId));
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
}
