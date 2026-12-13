package com.agenticsystemdesign.evals.evalset;

import com.agenticsystemdesign.evals.Conflict;
import com.agenticsystemdesign.evals.seed.Yaml;
import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.json.JsonMapper;

/**
 * Drafted cases (by a person or, in bulk, by a model) wait in case_drafts until someone reviews them. A review
 * either admits the draft through {@link CaseStore#admit}, the only way into the eval set, or rejects it with a
 * reason. Guarantee: only reviewed cases ever run; a draft is reviewed once.
 */
@Component
public class Drafts {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final CaseStore cases;
    private final JdbcClient jdbc;
    private final TransactionOperations tx;

    public Drafts(CaseStore cases, JdbcClient jdbc, TransactionOperations tx) {
        this.cases = cases;
        this.jdbc = jdbc;
        this.tx = tx;
    }

    public enum Decision { ADMIT, REJECT }

    /** A draft waiting for review. */
    public record Draft(String draftId, String caseId, String draftedBy, String message) { }

    /** @param admitted the case as admitted, or null when rejected */
    public record Review(String draftId, String status, String reviewer, String note, StoredCase admitted) { }

    /** Leniently, as the seed files are read: a drafted body may leave out fields that default to false or 0. */
    private static EvalCase body(String json) {
        return Yaml.convert(JSON.readTree(json), EvalCase.class);
    }

    private record Claimed(String body, String draftedBy) { }

    public List<Draft> pending() {
        return jdbc.sql("""
                        select draft_id, body::text as body, drafted_by from case_drafts
                        where status = 'PENDING' order by draft_id""")
                .query((rs, i) -> {
                    EvalCase c = body(rs.getString("body"));
                    return new Draft(rs.getString("draft_id"), c.caseId(), rs.getString("drafted_by"), c.message());
                }).list();
    }

    /**
     * Admits (into {@code split}, default TUNING) or rejects a pending draft, in one transaction.
     *
     * @throws IllegalArgumentException without a reviewer, a rejection without a reason, or an admission of a draft
     *                                  without a fixture or an expected outcome (it stays pending: reject it)
     * @throws NoSuchElementException   when the draft doesn't exist
     * @throws Conflict                 when it was already reviewed, or {@code split} is HELD_OUT for a case that
     *                                  has been TUNING
     */
    public Review review(String draftId, String reviewer, Decision decision, String note, Split split) {
        if (reviewer == null || reviewer.isBlank()) {
            throw new IllegalArgumentException("a review needs a reviewer");
        }
        if (decision == Decision.REJECT && (note == null || note.isBlank())) {
            throw new IllegalArgumentException("a rejection needs a reason, for whoever drafts the next case");
        }
        String outcome = decision == Decision.ADMIT ? "ADMITTED" : "REJECTED";
        return tx.execute(status -> {
            List<Claimed> claimed = jdbc.sql("""
                            update case_drafts set status = ?, review_note = ?
                            where draft_id = ? and status = 'PENDING'
                            returning body::text as body, drafted_by""")
                    .params(outcome, note, draftId)
                    .query((rs, i) -> new Claimed(rs.getString("body"), rs.getString("drafted_by"))).list();
            if (claimed.isEmpty()) {
                String reviewed = jdbc.sql("select status from case_drafts where draft_id = ?").param(draftId)
                        .query(String.class).optional()
                        .orElseThrow(() -> new NoSuchElementException("no draft " + draftId));
                throw new Conflict("draft " + draftId + " was reviewed already: " + reviewed);
            }
            if (decision == Decision.REJECT) {
                return new Review(draftId, outcome, reviewer, note, null);
            }
            EvalCase body = body(claimed.getFirst().body());
            body.requireAdmissible(); // throws: the transaction rolls back and the draft stays pending
            StoredCase admitted = cases.admit(body, new Provenance("draft:" + draftId, claimed.getFirst().draftedBy(),
                    reviewer, Instant.now(), note), split == null ? Split.TUNING : split);
            return new Review(draftId, outcome, reviewer, note, admitted);
        });
    }
}
