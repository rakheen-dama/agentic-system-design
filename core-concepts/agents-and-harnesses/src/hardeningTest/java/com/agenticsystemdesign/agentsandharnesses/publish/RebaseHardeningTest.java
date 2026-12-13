package com.agenticsystemdesign.agentsandharnesses.publish;

import static com.agenticsystemdesign.agentsandharnesses.publish.PublishParts.DESTINATION;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.agentsandharnesses.contracts.Proposal;
import com.agenticsystemdesign.agentsandharnesses.contracts.RebaseResult;
import com.agenticsystemdesign.agentsandharnesses.contracts.WorkspaceRef;
import com.agenticsystemdesign.agentsandharnesses.web.Identity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/**
 * Hardening, not the lesson. After BASE_MOVED the run's recorded edits are replayed on the new head: cleanly past a
 * teammate's unrelated merge, as a named conflict when the teammate changed the same text. A rebased change is a new
 * proposal, which replaces the old one.
 */
class RebaseHardeningTest {

    private PublishParts parts;
    private TeammateMergeController teammate;

    @BeforeEach
    void freshDatabase() {
        parts = PublishParts.fresh();
        teammate = new TeammateMergeController(parts.codeHost, new Identity(parts.properties), parts.properties);
    }

    @Test
    void theEditsReplayCleanlyPastAnUnrelatedMergeAndConflictWithTheSameText() {
        WorkspaceRef onR1 = parts.edit("run-1", "r1", "src/shop/DiscountPolicy.java",
                "new BigDecimal(\"10\")", "new BigDecimal(\"0.10\")");
        String before = parts.changes.snapshot("run-1", onR1).hash();

        String unrelated = mergedHead("unrelated");
        RebaseResult clean = parts.changes.rebase("run-1", onR1, unrelated);

        assertThat(clean.kind()).isEqualTo(RebaseResult.Kind.CLEAN);
        assertThat(clean.workspace()).isEqualTo(new WorkspaceRef("run-1", unrelated, 1));
        var rebased = parts.changes.snapshot("run-1", clean.workspace());
        assertThat(rebased.hash()).isNotEqualTo(before);            // a new hash: the old approval can't cover it
        assertThat(rebased.diff()).contains("0.10").doesNotContain("Invoice"); // the diff is against the new base

        String sameText = mergedHead("same-text");
        RebaseResult conflict = parts.changes.rebase("run-1", clean.workspace(), sameText);

        assertThat(conflict.kind()).isEqualTo(RebaseResult.Kind.CONFLICT);
        assertThat(conflict.workspace()).isEqualTo(clean.workspace());
        assertThat(conflict.conflict()).contains("src/shop/DiscountPolicy.java");
        assertThat(teammate.merge("ana", "same-text").getStatusCode()).isEqualTo(HttpStatus.CONFLICT); // already merged
    }

    @Test
    void aNewProposalSupersedesTheRunsPendingOneAndSavingTwiceChangesNothing() {
        WorkspaceRef onR1 = parts.edit("run-1", "r1", "src/shop/DiscountPolicy.java",
                "new BigDecimal(\"10\")", "new BigDecimal(\"0.10\")");
        Proposal old = parts.propose("run-1", onR1);
        Proposal rebased = parts.propose("run-1", parts.changes.rebase("run-1", onR1, mergedHead("unrelated")).workspace());
        parts.changes.saveProposal(rebased);                         // a retried activity
        parts.changes.saveProposal(old);                             // a late repeat of the older save

        assertThat(status(old)).isEqualTo("SUPERSEDED");
        assertThat(status(rebased)).isEqualTo("PENDING");
        assertThat(parts.count("select count(*) from proposals")).isEqualTo(2);
        assertThat(parts.proposals.latest("run-1").orElseThrow().snapshotHash()).isEqualTo(rebased.snapshotHash());
    }

    private String mergedHead(String touch) {
        assertThat(teammate.merge("ana", touch).getStatusCode()).isEqualTo(HttpStatus.OK);
        return parts.codeHost.head(DESTINATION);
    }

    private String status(Proposal proposal) {
        return parts.jdbc.sql("select status from proposals where run_id = :run and snapshot_hash = :hash")
                .param("run", proposal.runId()).param("hash", proposal.snapshotHash()).query(String.class).single();
    }
}
