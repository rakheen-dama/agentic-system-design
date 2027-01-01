package com.agenticsystemdesign.multiagentcoordination.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class RunTest {

    private static final int CALLS = 20;

    @Test
    void callsInFlightCannotReserveTheSameDollars() throws Exception {
        raceManyTimes(5, run -> {
            try {
                run.reserve(1);
            } catch (LimitException e) {
                // expected for all but five
            }
        }, run -> assertThat(run.totals()).isEqualTo(new Run.Totals(5, 0, 5, 5, 100)));
    }

    @Test
    void callsEndingTogetherLoseNoChargeAndNoEvent() throws Exception {
        raceManyTimes(100, run -> {
            run.reserve(1);
            run.settle(1, 1);
            run.record("CALL", Map.of());
        }, run -> {
            assertThat(run.totals()).isEqualTo(new Run.Totals(CALLS, CALLS, 0, 100, 100));
            assertThat(run.trace()).hasSize(CALLS).doesNotContainNull();
        });
    }

    /** Twenty threads released together, each round on a fresh run: a single round rarely catches a race. */
    private static void raceManyTimes(double budgetUsd, Consumer<Run> call, Consumer<Run> check) throws Exception {
        try (ExecutorService threads = Executors.newFixedThreadPool(CALLS)) {
            for (int round = 0; round < 5_000; round++) {
                Run run = new Run("race", budgetUsd, 100);
                CountDownLatch start = new CountDownLatch(1);
                var calls = IntStream.range(0, CALLS).<Future<?>>mapToObj(i -> threads.submit(() -> {
                    start.await();
                    call.accept(run);
                    return null;
                })).toList();
                start.countDown();
                for (Future<?> one : calls) {
                    one.get();
                }
                check.accept(run);
            }
        }
    }

    /** Without one lock around both, a snapshot could show a call's cost and not yet its event, or the other way round. */
    @Test
    void aSnapshotShowsTotalsAndTraceOfOneMoment() throws Exception {
        try (ExecutorService threads = Executors.newSingleThreadExecutor()) {
            for (int round = 0; round < 200; round++) {
                Run run = new Run("busy", 1_000, 1_000);
                Future<?> caller = threads.submit(() -> {
                    for (int i = 0; i < 300; i++) {
                        synchronized (run) { // a call that ends: its charge and its event belong together
                            run.reserve(1);
                            run.settle(1, 1);
                            run.record("CALL", Map.of());
                        }
                    }
                });
                while (!caller.isDone()) {
                    Run.Snapshot now = run.snapshot();
                    assertThat(now.trace()).hasSize(now.totals().calls());
                }
                caller.get(); // had a call failed, nothing above would have said so
                assertThat(run.snapshot().totals().calls()).isEqualTo(300);
                assertThat(run.snapshot().trace()).hasSize(300);
            }
        }
    }

    /** Among this many ids of eight hexadecimal digits, about ten pairs are equal. */
    @Test
    void noTwoRunsShareAnId() {
        Runs runs = new Runs(0.02, 8);

        assertThat(IntStream.range(0, 300_000).mapToObj(i -> runs.start().id()).distinct()).hasSize(300_000);
    }

    @Test
    void theLastTwoHundredRunsCanBeRead() {
        Runs runs = new Runs(0.02, 8);
        var ids = IntStream.range(0, 201).mapToObj(i -> runs.start().id()).toList();

        assertThat(runs.find(ids.getFirst())).isEmpty();
        assertThat(ids.subList(1, 201)).allSatisfy(id -> assertThat(runs.find(id)).isPresent());
    }

    @Test
    void aBadLimitIsRefused() {
        for (double bad : new double[] {0, -1, Double.NaN, Double.POSITIVE_INFINITY}) {
            assertThatIllegalArgumentException().isThrownBy(() -> new Run("bad", bad, 8));
            assertThatIllegalArgumentException().isThrownBy(() -> new Runs(bad, 8));
        }
        assertThatIllegalArgumentException().isThrownBy(() -> new Runs(0.02, 0));
        assertThat(new Runs(0.02, 8).start().totals()).isEqualTo(new Run.Totals(0, 0, 0, 0.02, 8));
    }
}
