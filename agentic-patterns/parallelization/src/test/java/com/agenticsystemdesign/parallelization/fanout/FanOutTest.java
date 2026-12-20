package com.agenticsystemdesign.parallelization.fanout;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.parallelization.fanout.BranchResult.Done;
import com.agenticsystemdesign.parallelization.fanout.BranchResult.TimedOut;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** The fan-out on its own, with plain lambdas where the model calls will be. */
@Timeout(20)
class FanOutTest {

    private final FanOut fanOut = new FanOut(BranchFailures::classify);

    @Test
    void sectionsRunAtTheSameTimeButNeverMoreThanTheLimit() {
        AtomicInteger inFlight = new AtomicInteger();
        AtomicInteger peak = new AtomicInteger();
        CountDownLatch threeTogether = new CountDownLatch(3);
        CountDownLatch aFourth = new CountDownLatch(1);
        Callable<Boolean> work = () -> {
            int now = inFlight.incrementAndGet();
            peak.accumulateAndGet(now, Math::max);
            if (now > 3) {
                aFourth.countDown();
            }
            threeTogether.countDown();
            boolean metTwoOthers = threeTogether.await(5, TimeUnit.SECONDS);
            aFourth.await(200, TimeUnit.MILLISECONDS); // gives a fourth every chance to join; none may
            inFlight.decrementAndGet();
            return metTwoOthers;
        };

        List<BranchResult<Boolean>> results = fanOut.run(branches(5, work),
                new Limits(3, Duration.ofSeconds(10), Duration.ofSeconds(15)));

        assertThat(results).extracting(BranchResult::id).as("in the order they were planned")
                .containsExactly("branch-1", "branch-2", "branch-3", "branch-4", "branch-5");
        assertThat(results).allSatisfy(result -> assertThat(result)
                .isInstanceOfSatisfying(Done.class, done -> assertThat(done.value()).isEqualTo(true)));
        assertThat(peak).as("branches working at the same time").hasValue(3);
    }

    @Test
    void theGroupDeadlineAlsoCoversBranchesStillWaitingForASlot() {
        AtomicInteger worked = new AtomicInteger();
        Callable<Void> hang = () -> {
            worked.incrementAndGet();
            new CountDownLatch(1).await();
            return null;
        };
        long start = System.nanoTime();

        List<BranchResult<Void>> results = fanOut.run(branches(5, hang),
                new Limits(1, Duration.ofSeconds(10), Duration.ofMillis(300)));

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
        assertThat(results).hasSize(5).allSatisfy(result -> assertThat(result).isInstanceOf(TimedOut.class));
        // One got the slot, whichever: the semaphore isn't fair. On a very slow machine the deadline can beat even that
        // one.
        int started = (int) results.stream().filter(result -> ((TimedOut<?>) result).started()).count();
        assertThat(started).isLessThanOrEqualTo(1);
        assertThat(Coverage.of(List.of("branch-1", "branch-2", "branch-3", "branch-4", "branch-5"), results, 1).gaps())
                .extracting(Coverage.Gap::reason).filteredOn(reason -> reason.startsWith("not started"))
                .hasSize(5 - started);
        assertThat(worked).as("branches that sent anything").hasValueLessThanOrEqualTo(started);
    }

    private static <T> List<Branch<T>> branches(int count, Callable<T> work) {
        return IntStream.rangeClosed(1, count).mapToObj(n -> new Branch<>("branch-" + n, work)).toList();
    }
}
