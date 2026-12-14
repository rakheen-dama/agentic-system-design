package com.agenticsystemdesign.incidentinvestigationagent.learning;

import com.agenticsystemdesign.incidentinvestigationagent.evals.EvalCase;
import com.agenticsystemdesign.incidentinvestigationagent.evals.EvalCases;
import com.agenticsystemdesign.incidentinvestigationagent.evals.EvalRecords;
import com.agenticsystemdesign.incidentinvestigationagent.evals.ReplayGrader;
import com.agenticsystemdesign.incidentinvestigationagent.evals.ReplayGrader.Outcome;
import com.agenticsystemdesign.incidentinvestigationagent.feedback.CauseConfirmed;
import com.agenticsystemdesign.incidentinvestigationagent.feedback.Confirmation;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.CauseKind;
import com.agenticsystemdesign.incidentinvestigationagent.world.World;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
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
 * Level-triggered: the event after the confirmation commits is a nudge; on start, every confirmation without its
 * note or case is handled again. Both writes are idempotent (one note per confirmation, case id from the
 * investigation). Jobs run one at a time, off the responder's request (the note is a model call).
 */
@Component
public class Learning {

    private static final Logger LOG = LoggerFactory.getLogger(Learning.class);
    static final Duration PRESERVED_WINDOW = Duration.ofMinutes(10);

    private final JdbcClient jdbc;
    private final EvalRecords evals;
    private final EvalCases cases;
    private final World world;
    private final NotesJob notes;
    private final ExecutorService oneAtATime = Executors.newSingleThreadExecutor(Thread.ofVirtual().factory());

    Learning(JdbcClient jdbc, EvalRecords evals, EvalCases cases, World world, NotesJob notes) {
        this.jdbc = jdbc;
        this.evals = evals;
        this.cases = cases;
        this.world = world;
        this.notes = notes;
    }

    @TransactionalEventListener(fallbackExecution = true)
    void on(CauseConfirmed event) {
        submit(event.investigationId());
    }

    @EventListener(ApplicationReadyEvent.class)
    void catchUp() {
        jdbc.sql("""
                        select c.investigation_id from confirmations c
                        where not exists (select 1 from notes n where n.investigation_id = c.investigation_id)
                          and not exists (select 1 from eval_cases e where e.source_investigation = c.investigation_id)
                        order by c.confirmed_at""")
                .query(String.class).list().forEach(this::submit);
    }

    private void submit(String investigationId) {
        oneAtATime.submit(() -> {
            try {
                learn(investigationId);
            } catch (RuntimeException e) {
                LOG.warn("learning from {}'s confirmation failed (retried on the next start): {}", investigationId,
                        e.toString());
            }
        });
    }

    void learn(String investigationId) {
        Confirmation c = jdbc.sql("""
                        select investigation_id, cause_kind, service, change_id, statement, confirmed_by, confirmed_at
                        from confirmations where investigation_id = :i""")
                .param("i", investigationId)
                .query((rs, n) -> new Confirmation(rs.getString(1), CauseKind.valueOf(rs.getString(2)),
                        rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6),
                        rs.getTimestamp(7).toInstant()))
                .single();
        Outcome outcome = evals.outcome(investigationId);
        var expected = new ReplayGrader.Expected(c.causeKind().name(), c.service(), c.changeId(), false, null);
        if (ReplayGrader.grade(expected, outcome).correct()) {
            notes.write(c);
            LOG.info("{}: the agent named the confirmed cause; note written", investigationId);
        } else {
            promote(c, outcome);
        }
    }

    /** The preserved window becomes a CANDIDATE case: snapshot first, so a case never exists without its realm. */
    private void promote(Confirmation c, Outcome outcome) {
        String caseId = "fb-" + c.investigationId();
        if (cases.find(caseId).isPresent()) {
            return; // cut once: the window is the one preserved when the cause was first confirmed
        }
        var inv = jdbc.sql("""
                        select i.realm, a.triggered_at,
                               coalesce((select w.scenario from world.incidents w
                                         where w.realm = i.realm and w.alert_at = a.triggered_at limit 1),
                                        'unknown') as scenario
                        from investigations i join alerts a on a.alert_id = i.primary_alert_id where i.id = :i""")
                .param("i", c.investigationId()).query().singleRow();
        Instant alertAt = ((Timestamp) inv.get("triggered_at")).toInstant();
        var draft = new EvalCase(caseId, EvalCase.Split.HELD_OUT, (String) inv.get("scenario"),
                (int) PRESERVED_WINDOW.toMinutes(), c.causeKind(), c.service(), c.changeId(), false,
                EvalCase.Status.CANDIDATE, EvalCase.Origin.FEEDBACK, c.investigationId(),
                outcome.named() == null ? null : outcome.named().changeId());
        world.snapshot((String) inv.get("realm"), draft.realm(), alertAt.plus(PRESERVED_WINDOW));
        cases.addCandidate(draft);
        LOG.info("{}: the agent missed the confirmed cause; CANDIDATE case {} awaits a reviewer", c.investigationId(),
                draft.caseId());
    }
}
