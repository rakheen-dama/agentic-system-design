package com.agenticsystemdesign.agentsandharnesses.context;

import com.agenticsystemdesign.agentsandharnesses.context.RunRecord.Entry;
import com.agenticsystemdesign.agentsandharnesses.contracts.RecordActivities;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunOutcome;
import com.agenticsystemdesign.agentsandharnesses.contracts.TaskRecord;
import com.agenticsystemdesign.agentsandharnesses.contracts.TaskSpec;
import com.agenticsystemdesign.agentsandharnesses.fixtures.Issues;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * The record's first and last entries. Guarantee: written once each. The task goes to seq 0 (insert-if-absent), and
 * the outcome to {@code run_outcomes} keyed by run id, so the retries and the detached scope that saves findings on
 * cancellation can call these as often as they like.
 */
@Component
public class RecordActivitiesImpl implements RecordActivities {

    private static final JsonMapper JSON = JsonMapper.shared();

    private final RunRecord record;
    private final Issues issues;
    private final JdbcClient db;

    public RecordActivitiesImpl(RunRecord record, Issues issues, JdbcClient db) {
        this.record = record;
        this.issues = issues;
        this.db = db;
    }

    @Override
    public void recordTask(TaskRecord task) {
        String text = task.subagent() ? SystemPrompts.question(task.question())
                : SystemPrompts.task(issues.get(task.issueId()));
        record.append(task.runId(), Entry.task(text));
    }

    @Override
    public void saveOutcome(String runId, TaskSpec spec, RunOutcome outcome) {
        db.sql("""
                insert into run_outcomes (run_id, task_id, issue_id, requester, status, summary, findings, spend_usd,
                                          turns, eval)
                values (?, ?, ?, ?, ?, ?, cast(? as jsonb), ?, ?, ?)
                on conflict (run_id) do nothing""")
                .params(runId, spec.taskId(), spec.issueId(), spec.requester().name(), outcome.status().name(),
                        outcome.summary() == null ? "" : outcome.summary(),
                        JSON.writeValueAsString(outcome.findings()), outcome.spendUsd(), outcome.turns(), spec.eval())
                .update();
    }
}
