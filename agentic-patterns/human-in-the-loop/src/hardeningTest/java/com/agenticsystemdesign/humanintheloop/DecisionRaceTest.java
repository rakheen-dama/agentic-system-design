package com.agenticsystemdesign.humanintheloop;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.humanintheloop.gateway.Message;
import com.agenticsystemdesign.humanintheloop.gateway.ScriptedModel;
import com.agenticsystemdesign.humanintheloop.support.DevServerDeskTest;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Decisions that meet each other, or the end of the wait, on a real Temporal server: the in-memory one breaks when an
 * Update meets a timer. Every run has an order of its own, so that only the race under test is in play.
 *
 * <p>No fixed delay hits such a moment on every machine: here the end of a wait takes effect well after the time on the
 * card. So each round moves the {@link #aim} of the next ones towards the moment where the outcome turns.
 */
class DecisionRaceTest extends DevServerDeskTest {

    private final ExecutorService pool = Executors.newFixedThreadPool(8);
    private final ExecutorService people = Executors.newVirtualThreadPerTaskExecutor();
    /** Milliseconds: how much later than its rival the decision under test is sent. */
    private final AtomicInteger aim = new AtomicInteger();

    @BeforeEach
    void anAgentThatAlwaysWantsTheWholeOrderBack() {
        model().respondWith(request -> {
            if (request.messages().getLast().role() == Message.Role.TOOL) {
                return ScriptedModel.reply("Goodbye");
            }
            String order = request.messages().getFirst().content().replaceAll("(?s).*order:\n(\\S+):.*", "$1");
            return ScriptedModel.toolCall("refund_order", WHOLE.replace("BW-3107", order));
        });
    }

    @AfterEach
    void close() {
        pool.shutdownNow();
        people.shutdownNow();
    }

    @Test
    void whenTwoPeopleDecideAtOnceTheFirstCountsAndTheOtherIsToldWhoWon() throws Exception {
        List<Boolean> benWon = new ArrayList<>(many(50, this::twoPeople));
        while (benWon.size() < 300 && !(benWon.contains(true) && benWon.contains(false))) {
            benWon.addAll(many(8, this::twoPeople)); // a slower machine needs more rounds to find the moment
        }
        System.out.printf("RACE two people: %d rounds, ben first in %d, aim ended at %d ms%n", benWon.size(),
                benWon.stream().filter(b -> b).count(), aim.get());
        assertThat(benWon).as("a race that only one side can win tests nothing").contains(true, false);
    }

    private boolean twoPeople(int round) {
        Claim claim = claim(60);
        CyclicBarrier together = new CyclicBarrier(2);
        Future<Answer> ana = people.submit(() -> {
            together.await();
            Thread.sleep(Math.max(0, aim.get())); // Ben's edit is judged first, so he needs a head start
            return decide("ana", claim.proposalId(), 1, approve());
        });
        Future<Answer> ben = people.submit(() -> {
            together.await();
            return decide("ben", claim.proposalId(), 1, editAmount("64", "Two seats"));
        });
        Answer a = get(ana);
        Answer b = get(ben);
        assertThat(List.of(a.status(), b.status())).containsExactlyInAnyOrder(200, 409);
        boolean benFirst = b.status() == 200;
        aim.addAndGet(benFirst ? -2 : 2);
        assertThat((benFirst ? a : b).detail()).isEqualTo("already decided by " + (benFirst ? "ben" : "ana"));
        finished(claim.runId());
        assertThat(ran(claim.runId())).containsExactly(benFirst ? "2 ben refunded £64.00 on " + claim.orderId()
                : "1 ana refunded £192.00 on " + claim.orderId());
        assertThat(refunded(claim.orderId())).isEqualTo(benFirst ? 64_00 : 192_00);
        return benFirst;
    }

    /** Runs until both answers have been seen often enough, so that a slow machine needs more runs, not luck. */
    @Test
    void aYesAtTheMomentOfExpiryIsEitherCarriedOutOrRefused() throws Exception {
        int yes = 0;
        int no = 0;
        while ((yes < 10 || no < 10) && yes + no < 300) {
            for (boolean accepted : many(8, round -> aroundExpiry(round % 2 == 0))) {
                yes += accepted ? 1 : 0;
                no += accepted ? 0 : 1;
            }
        }
        System.out.printf("RACE at expiry: %d runs, %d accepted and carried out, %d refused and not, aim ended at "
                + "%d ms after expires_at%n", yes + no, yes, no, aim.get());
        assertThat(yes).isGreaterThanOrEqualTo(10);
        assertThat(no).isGreaterThanOrEqualTo(10);
    }

    private boolean aroundExpiry(boolean edit) {
        Claim claim = claim(2);
        sleepUntil(claim.expiresAt() + aim.get() + ThreadLocalRandom.current().nextInt(-20, 20));
        Answer answer = edit ? decide("ben", claim.proposalId(), 1, editAmount("64", "Two seats"))
                : decide("ana", claim.proposalId(), 1, approve());
        aim.addAndGet(answer.status() == 200 ? 25 : -25);
        finished(claim.runId());
        assertThat(answer.status()).isIn(200, 409);
        long expected = answer.status() == 409 ? 0 : edit ? 64_00 : 192_00;
        assertThat(refunded(claim.orderId())).as("told %s, %s", answer.status(), answer.body()).isEqualTo(expected);
        assertThat(ran(claim.runId())).hasSize(expected == 0 ? 0 : 1);
        if (answer.status() == 409) {
            assertThat(answer.detail()).startsWith("expired: nobody decided by");
        }
        return answer.status() == 200;
    }

    @Test
    void aCardThatCanBeReadCanBeAnswered() throws Exception {
        many(100, round -> {
            Claim claim = claim(60);
            assertThat(decide("ben", claim.proposalId(), 1, editAmount("160", "She rang"))).extracting(Answer::status)
                    .as("version 1, as soon as its row is there").isEqualTo(200);
            row(claim.proposalId(), 2);
            Answer answer = decide("ana", claim.proposalId(), 2, approve());
            assertThat(answer.status()).as("version 2: %s", answer.body()).isEqualTo(200);
            finished(claim.runId());
            assertThat(refunded(claim.orderId())).isEqualTo(160_00);
            return true;
        });
    }

    private record Claim(String runId, String orderId, String proposalId, long expiresAt) { }

    private Claim claim(int expirySeconds) {
        String order = "T-" + UUID.randomUUID().toString().substring(0, 8);
        jdbc.sql("insert into orders (id, customer, seats, performance_id, paid_pence) "
                + "values (:id, 'Imogen Hale', 6, 'GO-16A', 19200)").param("id", order).update();
        String run = write(Map.of("orderId", order, "message", CLAIM, "expirySeconds", expirySeconds));
        return new Claim(run, order, run + "-1", row(run + "-1", 1));
    }

    /** Waits for a version's row as closely as it can, and returns when its card expires. */
    private long row(String proposalId, int version) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (System.nanoTime() < deadline) {
            Optional<Timestamp> expires = jdbc.sql("select expires_at from proposal_versions "
                    + "where proposal_id = :id and version = :version").param("id", proposalId)
                    .param("version", version).query(Timestamp.class).optional();
            if (expires.isPresent()) {
                return expires.get().getTime();
            }
            sleepUntil(System.currentTimeMillis() + 1);
        }
        throw new AssertionError("no version " + version + " of " + proposalId);
    }

    private <T> List<T> many(int rounds, IntFunction<T> round) throws Exception {
        List<Future<T>> running = new ArrayList<>();
        for (int i = 0; i < rounds; i++) {
            int n = i;
            running.add(pool.submit(() -> round.apply(n)));
        }
        List<T> results = new ArrayList<>();
        for (Future<T> r : running) {
            results.add(get(r));
        }
        return results;
    }

    private static <T> T get(Future<T> result) {
        try {
            return result.get(2, TimeUnit.MINUTES);
        } catch (Exception e) {
            throw new AssertionError(e.getCause() != null ? e.getCause().getMessage() : "timed out", e);
        }
    }

    private static void sleepUntil(long millis) {
        try {
            Thread.sleep(Math.max(0, millis - System.currentTimeMillis()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
