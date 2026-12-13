package com.agenticsystemdesign.agentsandharnesses.context;

import com.agenticsystemdesign.agentsandharnesses.context.RunRecord.Entry;
import com.agenticsystemdesign.agentsandharnesses.contracts.Findings;
import com.agenticsystemdesign.agentsandharnesses.contracts.RecordActivities;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunOutcome;
import com.agenticsystemdesign.agentsandharnesses.contracts.TaskRecord;
import com.agenticsystemdesign.agentsandharnesses.contracts.TaskSpec;
import com.agenticsystemdesign.agentsandharnesses.fixtures.Issues;
import com.agenticsystemdesign.agentsandharnesses.trace.Metering;
import java.math.BigDecimal;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * The record's first and last entries. Guarantee: written once each. The task goes to seq 0 (insert-if-absent), and
 * the outcome to {@code run_outcomes} keyed by run id, so the retries and the detached scope that saves findings on
 * cancellation can call these as often as they like. The outcome's spend is what the trace metered for the run and
 * its subagents ({@link Metering}), read once the run's calls have all ended; the first save's figure stands.
 */
@Component
public class RecordActivitiesImpl implements RecordActivities {

    private static final JsonMapper JSON = JsonMapper.shared();

    private final RunRecord record;
    private final Issues issues;
    private final JdbcClient db;
    private final Metering metering;

    public RecordActivitiesImpl(RunRecord record, Issues issues, JdbcClient db, Metering metering) {
        this.record = record;
        this.issues = issues;
        this.db = db;
        this.metering = metering;
    }

    /** Findings Postgres can store: notes and text echo tool errors and model output, where a NUL may hide. */
    private static Findings storable(Findings findings) {
        return new Findings(findings.notes().stream().map(RunRecord::storable).toList(),
                RunRecord.storable(findings.lastText()), findings.verdict(), findings.spentUsd(),
                findings.reservedUsd());
    }

    @Override
    public void recordTask(TaskRecord task) {
        String text = task.subagent() ? SystemPrompts.question(task.question())
                : SystemPrompts.task(issues.get(task.issueId()));
        record.append(task.runId(), Entry.task(text));
    }

    @Override
    public RunOutcome saveOutcome(String runId, TaskSpec spec, RunOutcome outcome) {
        double metered = metering.totals(runId).costUsd();
        db.sql("""
                insert into run_outcomes (run_id, task_id, issue_id, requester, status, summary, findings, spend_usd,
                                          reserved_usd, turns, eval)
                values (?, ?, ?, ?, ?, ?, cast(? as jsonb), ?, ?, ?, ?)
                on conflict (run_id) do nothing""")
                .params(runId, spec.taskId(), spec.issueId(), spec.requester().name(), outcome.status().name(),
                        RunRecord.storable(outcome.summary() == null ? "" : outcome.summary()),
                        JSON.writeValueAsString(storable(outcome.findings())), metered, outcome.reservedUsd(), outcome.turns(),
                        spec.eval())
                .update();
        double saved = db.sql("select spend_usd from run_outcomes where run_id = ?").param(runId)
                .query(BigDecimal.class).single().doubleValue();
        return outcome.withSpend(saved);
    }
}
