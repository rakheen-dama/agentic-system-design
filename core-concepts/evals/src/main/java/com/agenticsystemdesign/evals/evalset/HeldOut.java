package com.agenticsystemdesign.evals.evalset;

import com.agenticsystemdesign.evals.run.GradedTrial;
import com.agenticsystemdesign.evals.run.Runs;
import java.util.List;
import java.util.NoSuchElementException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

/**
 * The only way to read a held-out case's trials. Held-out cases are reported in aggregate; once someone has read
 * one's reply, trace and grades, it can guide the next change, so it is no longer unseen.
 *
 * <p>Guarantee: the details and the move to TUNING happen in one transaction. Either the reader gets the details
 * and the case is TUNING from then on, for good, or neither happens.
 */
@Component
public class HeldOut {

    private final JdbcCaseStore cases;
    private final Runs runs;
    private final JdbcClient jdbc;
    private final TransactionOperations tx;

    public HeldOut(JdbcCaseStore cases, Runs runs, JdbcClient jdbc, TransactionOperations tx) {
        this.cases = cases;
        this.runs = runs;
        this.jdbc = jdbc;
        this.tx = tx;
    }

    /** @param spent true when this reveal moved the case out of HELD_OUT (false: it was TUNING already) */
    public record Reveal(String caseId, String runId, String reviewer, boolean spent, List<GradedTrial> trials) { }

    public Reveal reveal(String caseId, String runId, String reviewer) {
        if (reviewer == null || reviewer.isBlank()) {
            throw new IllegalArgumentException("say who is reading the case: a reveal is recorded against a person");
        }
        return tx.execute(status -> {
            List<GradedTrial> details = runs.graded(runId).stream()
                    .filter(t -> t.key().caseId().equals(caseId)).toList();
            if (details.isEmpty()) {
                throw new NoSuchElementException("run " + runId + " has no trial of case " + caseId);
            }
            boolean heldOut = cases.currentSplit(caseId).orElse(Split.TUNING) == Split.HELD_OUT;
            if (heldOut) {
                jdbc.sql("insert into case_splits (case_id, split, reason) values (?, 'TUNING', ?)")
                        .params(caseId, "details read by " + reviewer + " for run " + runId).update();
            }
            return new Reveal(caseId, runId, reviewer, heldOut, details);
        });
    }
}
