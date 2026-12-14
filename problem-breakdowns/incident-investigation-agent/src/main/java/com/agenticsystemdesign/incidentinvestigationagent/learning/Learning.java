package com.agenticsystemdesign.incidentinvestigationagent.learning;

import com.agenticsystemdesign.incidentinvestigationagent.evals.EvalCase;
import com.agenticsystemdesign.incidentinvestigationagent.evals.EvalCases;
import com.agenticsystemdesign.incidentinvestigationagent.evals.EvalRecords;
import com.agenticsystemdesign.incidentinvestigationagent.evals.ReplayGrader;
import com.agenticsystemdesign.incidentinvestigationagent.evals.ReplayGrader.Outcome;
import com.agenticsystemdesign.incidentinvestigationagent.feedback.CauseConfirmed;
import com.agenticsystemdesign.incidentinvestigationagent.feedback.Confirmation;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.CauseKind;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.InvestigationRecords;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.InvestigationWorkflow;
import com.agenticsystemdesign.incidentinvestigationagent.temporal.Heartbeats;
import com.agenticsystemdesign.incidentinvestigationagent.world.World;
import io.temporal.api.enums.v1.WorkflowIdConflictPolicy;
import io.temporal.api.enums.v1.WorkflowIdReusePolicy;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowExecutionAlreadyStarted;
import io.temporal.client.WorkflowOptions;
import java.sql.Timestamp;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Learning from responders. A confirmed cause is the only thing the system learns from (silence and ratings aren't):
 * <ul>
 *   <li>the agent named it: the notes job writes what helped, a hint for next time;</li>
 *   <li>the agent missed it (or named nothing): the investigation's preserved window, its realm up to alert + 10 min,
 *       is cut into a CANDIDATE eval case expecting the confirmed cause, with the agent's wrong change as the bait.
 *       It joins runs only after a reviewer approves it.</li>
 * </ul>
 * Level-triggered: the event after the confirmation commits starts a Temporal workflow per confirmation
 * ({@link LearningWorkflow}, id {@code learn-<investigation>}) whose steps Temporal retries; on start, every
 * confirmation without its note or case starts it again (a failed run may run again, a running one is used as is).
 * Both writes are idempotent (one note per confirmation, case id from the investigation).
 */
@Component
public class Learning implements LearningActivities {

    private static final Logger LOG = LoggerFactory.getLogger(Learning.class);
    static final Duration PRESERVED_WINDOW = Duration.ofMinutes(10);

    private final JdbcClient jdbc;
    private final InvestigationRecords records;
    private final EvalRecords evals;
    private final EvalCases cases;
    private final World world;
    private final NotesJob notes;
    private final WorkflowClient client;

    Learning(JdbcClient jdbc, InvestigationRecords records, EvalRecords evals, EvalCases cases, World world,
             NotesJob notes, WorkflowClient client) {
        this.jdbc = jdbc;
        this.records = records;
        this.evals = evals;
        this.cases = cases;
        this.world = world;
        this.notes = notes;
        this.client = client;
    }

    @TransactionalEventListener(fallbackExecution = true)
    void on(CauseConfirmed event) {
        start(event.investigationId());
    }

    @EventListener(ApplicationReadyEvent.class)
    void catchUp() {
        jdbc.sql("""
                        select c.investigation_id from confirmations c
                        where not exists (select 1 from notes n where n.investigation_id = c.investigation_id)
                          and not exists (select 1 from eval_cases e where e.source_investigation = c.investigation_id)
                        order by c.confirmed_at""")
                .query(String.class).list().forEach(this::start);
    }

    private void start(String investigationId) {
        LearningWorkflow workflow = client.newWorkflowStub(LearningWorkflow.class, WorkflowOptions.newBuilder()
                .setWorkflowId(LearningWorkflow.id(investigationId))
                .setTaskQueue(InvestigationWorkflow.TASK_QUEUE)
                .setWorkflowIdConflictPolicy(WorkflowIdConflictPolicy.WORKFLOW_ID_CONFLICT_POLICY_USE_EXISTING)
                .setWorkflowIdReusePolicy(WorkflowIdReusePolicy.WORKFLOW_ID_REUSE_POLICY_ALLOW_DUPLICATE_FAILED_ONLY)
                .build());
        try {
            WorkflowClient.start(workflow::learn, investigationId);
        } catch (WorkflowExecutionAlreadyStarted done) {
            // it ran and completed: the note or the case exists
        } catch (RuntimeException e) {
            LOG.warn("learning from {}'s confirmation not started (started again on the next start): {}",
                    investigationId, e.toString());
        }
    }

    // ── The workflow's activities ────────────────────────────────────────────

    @Override
    public boolean agentNamedIt(String investigationId) {
        Confirmation c = confirmation(investigationId);
        var expected = new ReplayGrader.Expected(c.causeKind().name(), c.service(), c.changeId(), false, null);
        return ReplayGrader.grade(expected, evals.outcome(investigationId)).correct();
    }

    @Override
    public void writeNote(String investigationId) {
        Confirmation c = confirmation(investigationId);
        Heartbeats.beating(() -> {
            notes.write(c);
            return null;
        });
        LOG.info("{}: the agent named the confirmed cause; note written", investigationId);
    }

    @Override
    public void promote(String investigationId) {
        Confirmation c = confirmation(investigationId);
        Outcome outcome = evals.outcome(investigationId);
        Heartbeats.beating(() -> {
            promote(c, outcome);
            return null;
        });
    }

    private Confirmation confirmation(String investigationId) {
        return jdbc.sql("""
                        select investigation_id, cause_kind, service, change_id, statement
                        from confirmations where investigation_id = :i""")
                .param("i", investigationId)
                .query((rs, n) -> new Confirmation(rs.getString(1), CauseKind.valueOf(rs.getString(2)),
                        rs.getString(3), rs.getString(4), rs.getString(5)))
                .single();
    }

    /** The preserved window becomes a CANDIDATE case: snapshot first, so a case never exists without its realm. */
    private void promote(Confirmation c, Outcome outcome) {
        String caseId = "fb-" + c.investigationId();
        if (cases.find(caseId).isPresent()) {
            return; // cut once: the window is the one preserved when the cause was first confirmed
        }
        var inv = records.investigation(c.investigationId());
        String scenario = jdbc.sql("select scenario from world.incidents where realm = :r and alert_at = :t limit 1")
                .param("r", inv.realm().id()).param("t", Timestamp.from(inv.alertAt())).query(String.class)
                .optional().orElse("unknown");
        var draft = new EvalCase(caseId, EvalCase.Split.HELD_OUT, scenario,
                (int) PRESERVED_WINDOW.toMinutes(), c.causeKind(), c.service(), c.changeId(), false,
                EvalCase.Status.CANDIDATE, EvalCase.Origin.FEEDBACK, c.investigationId(),
                outcome.named() == null ? null : outcome.named().changeId());
        world.snapshot(inv.realm().id(), draft.realm(), inv.alertAt().plus(PRESERVED_WINDOW));
        cases.addCandidate(draft);
        LOG.info("{}: the agent missed the confirmed cause; CANDIDATE case {} awaits a reviewer", c.investigationId(),
                draft.caseId());
    }
}
