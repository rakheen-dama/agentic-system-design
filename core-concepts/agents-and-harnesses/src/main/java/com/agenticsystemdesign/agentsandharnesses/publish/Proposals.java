package com.agenticsystemdesign.agentsandharnesses.publish;

import com.agenticsystemdesign.agentsandharnesses.contracts.Decision;
import com.agenticsystemdesign.agentsandharnesses.contracts.Proposal;
import com.agenticsystemdesign.agentsandharnesses.contracts.Verdict;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The proposals a maintainer is shown: a read model of what the workflow asked for. The workflow's history decides;
 * these rows display it.
 *
 * <p><b>Guarantee:</b> one row per (run, snapshot hash), and at most one PENDING row per run: saving a new proposal
 * supersedes the run's older pending one in the same transaction, and an approved one too (a run proposes again
 * only after its approved hash met a moved base, so that hash was never published). Only the save that inserts the
 * row supersedes: saving a proposal again, even after a newer one, changes nothing. A decided proposal shows who
 * decided (APPROVED or REJECTED, then PUBLISHED), never PENDING.
 */
@Component
public class Proposals {

    /** A proposal as {@code GET /runs/{id}/proposal} shows it. */
    public record View(String runId, String snapshotHash, String baseRevision, String destination, String status,
                       Verdict verdict, String diff, String decidedBy, String comment) { }

    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;

    public Proposals(JdbcClient jdbc, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    public void save(Proposal proposal) {
        transactions.executeWithoutResult(status -> {
            int inserted = jdbc.sql("""
                    insert into proposals (run_id, snapshot_hash, base_revision, destination, verdict)
                    values (:runId, :hash, :base, :destination, cast(:verdict as jsonb))
                    on conflict (run_id, snapshot_hash) do nothing""")
                    .param("runId", proposal.runId()).param("hash", proposal.snapshotHash())
                    .param("base", proposal.baseRevision()).param("destination", proposal.destination())
                    .param("verdict", Json.write(proposal.verdict()))
                    .update();
            if (inserted == 0) {
                return; // a repeat (a retry, or a late copy of an older save): it must not supersede a newer one
            }
            jdbc.sql("""
                    update proposals set status = 'SUPERSEDED'
                    where run_id = :runId and status in ('PENDING', 'APPROVED') and snapshot_hash <> :hash""")
                    .param("runId", proposal.runId()).param("hash", proposal.snapshotHash()).update();
        });
    }

    /**
     * The maintainer's accepted decision: APPROVED or REJECTED, by whom, with their comment. Only a PENDING row
     * changes, so a retry changes nothing and a published row stays PUBLISHED.
     */
    public void recordDecision(Proposal proposal, Decision decision) {
        jdbc.sql("""
                update proposals set status = :status, decided_by = :decidedBy, comment = :comment,
                                     decided_at = coalesce(decided_at, now())
                where run_id = :runId and snapshot_hash = :hash and status = 'PENDING'""")
                .param("status", decision.approved() ? "APPROVED" : "REJECTED")
                .param("decidedBy", decision.decidedBy().name()).param("comment", decision.comment())
                .param("runId", proposal.runId()).param("hash", proposal.snapshotHash())
                .update();
    }

    /** Idempotent: a retried publish marks the same row again. */
    public void markPublished(Proposal proposal, String approvedBy) {
        jdbc.sql("""
                update proposals set status = 'PUBLISHED', decided_by = :approvedBy,
                                     decided_at = coalesce(decided_at, now())
                where run_id = :runId and snapshot_hash = :hash""")
                .param("approvedBy", approvedBy).param("runId", proposal.runId())
                .param("hash", proposal.snapshotHash())
                .update();
    }

    /** The run's pending proposal, or else its latest one. */
    public Optional<View> latest(String runId) {
        return jdbc.sql("""
                select p.run_id, p.snapshot_hash, p.base_revision, p.destination, p.status, p.verdict::text as verdict,
                       s.diff, p.decided_by, p.comment
                from proposals p join snapshots s on s.hash = p.snapshot_hash
                where p.run_id = :runId
                order by (p.status = 'PENDING') desc, p.created_at desc
                limit 1""")
                .param("runId", runId)
                .query((rs, row) -> new View(rs.getString("run_id"), rs.getString("snapshot_hash"),
                        rs.getString("base_revision"), rs.getString("destination"), rs.getString("status"),
                        Json.read(rs.getString("verdict"), Verdict.class), rs.getString("diff"),
                        rs.getString("decided_by"), rs.getString("comment")))
                .optional();
    }
}
