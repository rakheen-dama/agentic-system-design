package com.agenticsystemdesign.agentsandharnesses;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.agentsandharnesses.contracts.ModelAdapter;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunOutcome;
import com.agenticsystemdesign.agentsandharnesses.support.HarnessTestSupport;
import io.temporal.api.enums.v1.EventType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** WP0's wiring check: replaced by the core path (C1...) once the real run exists. */
class SkeletonWiringTest extends HarnessTestSupport {

    @Autowired ModelAdapter adapter;

    @Test
    void aRunStartsOnTheEngineAndItsActivitiesRunOnTheAppsWorkers() {
        String taskId = newTaskId();

        RunOutcome outcome = newRun(taskId).run(maintainerTask(taskId, "ISSUE-101"));

        assertThat(outcome.status()).isEqualTo(RunOutcome.Status.INCOMPLETE);
        var history = client.fetchHistory(taskId).getHistory().getEventsList();
        // The run records its task, takes a slot (Postgres), and saves its outcome and releases the slot at the end.
        assertThat(history).filteredOn(e -> e.getEventType() == EventType.EVENT_TYPE_ACTIVITY_TASK_SCHEDULED)
                .extracting(e -> e.getActivityTaskScheduledEventAttributes().getActivityType().getName())
                .contains("RecordRecordTask", "AdmissionAcquireSlot", "RecordSaveOutcome", "AdmissionReleaseSlot");
        assertThat(history.getLast().getEventType()).isEqualTo(EventType.EVENT_TYPE_WORKFLOW_EXECUTION_COMPLETED);

        // The test's scripted model wins over the skeleton's fallback adapter.
        assertThat(adapter).isSameAs(model);
        // Flyway created every table of the run's state.
        assertThat(jdbc.sql("""
                select count(*) from information_schema.tables where table_schema = 'public' and table_name in
                ('run_messages', 'artifacts', 'workspace_edits', 'snapshots', 'proposals', 'code_revisions',
                 'branches', 'publications', 'run_slots', 'trace_events', 'run_outcomes')""")
                .query(Integer.class).single()).isEqualTo(11);
    }
}
