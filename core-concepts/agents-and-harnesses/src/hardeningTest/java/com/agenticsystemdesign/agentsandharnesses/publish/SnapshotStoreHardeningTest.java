package com.agenticsystemdesign.agentsandharnesses.publish;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.agentsandharnesses.contracts.SnapshotHash;
import com.agenticsystemdesign.agentsandharnesses.contracts.WorkspaceRef;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Hardening, not the lesson. A snapshot hash names exactly one tree on one base, and every byte of it. */
class SnapshotStoreHardeningTest {

    private static final String DISCOUNTS = "src/shop/DiscountPolicy.java";
    private static final String TEN_PERCENT = "\"SAVE10\", new BigDecimal(\"10\")";
    private static final String FIXED = "\"SAVE10\", new BigDecimal(\"0.10\")";

    private PublishParts parts;

    @BeforeEach
    void freshDatabase() {
        parts = PublishParts.fresh();
    }

    @Test
    void theSameWorkspaceAlwaysGivesTheSameHash() {
        WorkspaceRef runA = parts.edit("run-a", "r1", DISCOUNTS, TEN_PERCENT, FIXED);
        WorkspaceRef runB = parts.edit("run-b", "r1", DISCOUNTS, TEN_PERCENT, FIXED);

        var first = parts.snapshots.freeze("run-a", runA);
        var retried = parts.snapshots.freeze("run-a", runA);       // a retried activity, or another worker
        var otherRun = parts.snapshots.freeze("run-b", runB);       // the same tree reached by another run

        assertThat(retried.hash()).isEqualTo(first.hash());
        assertThat(otherRun.hash()).isEqualTo(first.hash());
        assertThat(parts.count("select count(*) from snapshots")).isEqualTo(1);
        // What is stored is what was hashed: the verifier recomputes the hash from these bytes.
        var stored = parts.snapshots.files(first.hash());
        assertThat(stored).isEqualTo(parts.trees.tree(runA));
        assertThat(SnapshotHash.of("r1", stored)).isEqualTo(first.hash());
        assertThat(first.diff()).contains("--- a/" + DISCOUNTS, "+++ b/" + DISCOUNTS,
                "-            " + TEN_PERCENT + ",", "+            " + FIXED + ",");

        var untouched = parts.snapshots.freeze("run-a", new WorkspaceRef("run-a", "r1", 0));
        assertThat(untouched.hash()).isNotEqualTo(first.hash());
        assertThat(untouched.diff()).isEmpty();
    }

    @Test
    void lineEndingsAndDeletionsChangeTheHashAndShowInTheDiff() {
        String original = parts.codeHost.revision("r1").files().get(DISCOUNTS);
        var fixed = parts.snapshots.freeze("run-a", parts.edit("run-a", "r1", DISCOUNTS, TEN_PERCENT, FIXED));
        var crlf = parts.snapshots.freeze("run-b",
                parts.edit("run-b", "r1", DISCOUNTS, null, original.replace("\n", "\r\n")));
        var deleted = parts.snapshots.freeze("run-c", parts.edit("run-c", "r1", "src/shop/Invoice.java", "", null));

        assertThat(List.of(fixed.hash(), crlf.hash(), deleted.hash())).doesNotHaveDuplicates();
        // A maintainer sees the line endings change rather than approving it unseen...
        assertThat(crlf.diff()).contains("--- a/" + DISCOUNTS).contains("\r");
        // ...and a deleted file as a deletion.
        assertThat(deleted.diff()).contains("--- a/src/shop/Invoice.java", "+++ /dev/null");
        assertThat(parts.snapshots.files(deleted.hash())).doesNotContainKey("src/shop/Invoice.java");
    }

    @Test
    void aTreeWithTwoPathsThatDifferOnlyInCaseIsNeverFrozen() {
        // On a case-insensitive disk these are one file: what is verified or checked out wouldn't be what is approved.
        WorkspaceRef twins = parts.edit("run-a", "r1", "src/shop/checkout.java", null, "package shop;\n");

        assertThatThrownBy(() -> parts.snapshots.freeze("run-a", twins)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("differ only in case").hasMessageContaining("src/shop/Checkout.java");
        assertThat(parts.count("select count(*) from snapshots")).isZero();
    }
}
