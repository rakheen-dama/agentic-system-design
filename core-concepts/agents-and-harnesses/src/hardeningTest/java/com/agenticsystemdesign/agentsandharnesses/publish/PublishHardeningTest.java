package com.agenticsystemdesign.agentsandharnesses.publish;

import static com.agenticsystemdesign.agentsandharnesses.publish.PublishParts.DESTINATION;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.agentsandharnesses.contracts.FailureTypes;
import com.agenticsystemdesign.agentsandharnesses.contracts.Proposal;
import com.agenticsystemdesign.agentsandharnesses.contracts.PublishResult;
import com.agenticsystemdesign.agentsandharnesses.contracts.PublishResult.Kind;
import io.temporal.failure.ApplicationFailure;
import java.util.List;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Hardening, not the lesson (H4). Exactly once comes from structure: a unique idempotency key and a compare-and-set
 * on the branch head, in one transaction. No locks, no "already published?" check beforehand.
 */
class PublishHardeningTest {

    private static final String DISCOUNTS = "src/shop/DiscountPolicy.java";

    private PublishParts parts;

    @BeforeEach
    void freshDatabase() {
        parts = PublishParts.fresh();
    }

    @Test
    void twoPublishesWithTheSameKeyMakeOnePublication() throws Exception {
        Proposal proposal = parts.propose("run-1", parts.edit("run-1", "r1", DISCOUNTS,
                "new BigDecimal(\"10\")", "new BigDecimal(\"0.10\")"));
        String key = "run-1:" + proposal.snapshotHash();

        // Eight attempts at once: a retried activity whose first attempt is still running, and then some.
        List<PublishResult> results = all(8, () -> parts.changes.publish(key, proposal, "ana"));

        assertThat(results).filteredOn(r -> r.kind() == Kind.PUBLISHED).hasSize(1);
        assertThat(results).filteredOn(r -> r.kind() == Kind.ALREADY_PUBLISHED).hasSize(7);
        String revision = results.getFirst().revision();
        assertThat(results).extracting(PublishResult::revision).containsOnly(revision);
        assertThat(parts.count("select count(*) from publications")).isEqualTo(1);
        assertThat(parts.codeHost.head(DESTINATION)).isEqualTo(revision);
        var published = parts.codeHost.revision(revision);
        assertThat(published.parent()).isEqualTo("r1");
        assertThat(published.files()).isEqualTo(parts.snapshots.files(proposal.snapshotHash()));
        assertThat(parts.proposals.latest("run-1").orElseThrow())
                .extracting(Proposals.View::status, Proposals.View::decidedBy).containsExactly("PUBLISHED", "ana");

        // A retry after the commit, even once a teammate has merged on top, finds its own publication: the key is
        // claimed before the head is compared, so it never mistakes its own success for a moved base.
        String teammate = parts.codeHost.commit(DESTINATION, revision, published.files(), "teammate", "bob")
                .orElseThrow();
        PublishResult retry = parts.changes.publish(key, proposal, "ana");

        assertThat(retry).isEqualTo(new PublishResult(Kind.ALREADY_PUBLISHED, revision, teammate));
        assertThat(parts.count("select count(*) from publications")).isEqualTo(1);
    }

    @Test
    void aPublishOntoAMovedBaseChangesNothingAndNamesTheNewHead() {
        Proposal proposal = parts.propose("run-1", parts.edit("run-1", "r1", DISCOUNTS,
                "new BigDecimal(\"10\")", "new BigDecimal(\"0.10\")"));
        var files = new TreeMap<>(parts.codeHost.revision("r1").files());
        files.put("NOTES.md", "a teammate's note\n");
        String moved = parts.codeHost.commit(DESTINATION, "r1", files, "teammate", "bob").orElseThrow();

        PublishResult result = parts.changes.publish("run-1:" + proposal.snapshotHash(), proposal, "ana");

        assertThat(result).isEqualTo(new PublishResult(Kind.BASE_MOVED, null, moved));
        assertThat(parts.codeHost.head(DESTINATION)).isEqualTo(moved);
        assertThat(parts.count("select count(*) from publications")).isZero();
        assertThat(parts.proposals.latest("run-1").orElseThrow().status()).isEqualTo("PENDING");
    }

    @Test
    void twoRunsApprovedOnTheSameBasePublishOneAndTheOtherFindsTheBaseMoved() throws Exception {
        Proposal first = parts.propose("run-1", parts.edit("run-1", "r1", DISCOUNTS,
                "new BigDecimal(\"10\")", "new BigDecimal(\"0.10\")"));
        Proposal second = parts.propose("run-2", parts.edit("run-2", "r1", DISCOUNTS,
                "new BigDecimal(\"25\")", "new BigDecimal(\"0.25\")"));

        List<PublishResult> results = all(2, List.of(
                () -> parts.changes.publish("run-1:" + first.snapshotHash(), first, "ana"),
                () -> parts.changes.publish("run-2:" + second.snapshotHash(), second, "ana")));

        assertThat(results).extracting(PublishResult::kind).containsExactlyInAnyOrder(Kind.PUBLISHED, Kind.BASE_MOVED);
        String winner = results.stream().filter(r -> r.kind() == Kind.PUBLISHED).findFirst().orElseThrow().revision();
        assertThat(results).filteredOn(r -> r.kind() == Kind.BASE_MOVED).extracting(PublishResult::currentHead)
                .containsExactly(winner);
        assertThat(parts.count("select count(*) from publications")).isEqualTo(1);
    }

    private static List<PublishResult> all(int copies, Callable<PublishResult> task) throws Exception {
        return all(copies, IntStream.range(0, copies).mapToObj(i -> task).toList());
    }

    /** Starts every task at the same moment, each on its own thread and connection. */
    private static List<PublishResult> all(int threads, List<Callable<PublishResult>> tasks) throws Exception {
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(threads)) {
            List<Future<PublishResult>> futures = tasks.stream().map(task -> pool.submit(() -> {
                start.await();
                return task.call();
            })).toList();
            start.countDown();
            return futures.stream().map(PublishHardeningTest::get).toList();
        }
    }

    private static PublishResult get(Future<PublishResult> future) {
        try {
            return future.get();
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void aSnapshotThatIsNotThereIsAHarnessBugNoRetryCanFix() {
        Proposal proposal = parts.propose("run-1", parts.edit("run-1", "r1", DISCOUNTS,
                "new BigDecimal(\"10\")", "new BigDecimal(\"0.10\")"));
        var missing = new Proposal("run-1", "0".repeat(64), "r1", DESTINATION, proposal.verdict());

        assertThatThrownBy(() -> parts.changes.publish("run-1:missing", missing, "ana"))
                .isInstanceOfSatisfying(ApplicationFailure.class, failure -> {
                    assertThat(failure.getType()).isEqualTo(FailureTypes.HARNESS_BUG);
                    assertThat(failure.isNonRetryable()).isTrue();
                });
        assertThat(parts.count("select count(*) from publications")).isZero();
    }
}
