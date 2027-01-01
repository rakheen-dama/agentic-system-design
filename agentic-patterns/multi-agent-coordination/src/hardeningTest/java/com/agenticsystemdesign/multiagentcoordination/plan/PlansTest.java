package com.agenticsystemdesign.multiagentcoordination.plan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.multiagentcoordination.mill.Mill;
import com.agenticsystemdesign.multiagentcoordination.mill.Party;
import com.agenticsystemdesign.multiagentcoordination.run.Runs;
import com.agenticsystemdesign.multiagentcoordination.sheet.Rules;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** Plans by their ids: how many at once, and that every one of them ends. */
@ExtendWith(OutputCaptureExtension.class)
class PlansTest {

    private static final Party SIXTY = new Party(60, 17, 22, 2500);

    private final CountDownLatch thinking = new CountDownLatch(1);
    private final Plans plans = plans((version, run, onTheWay) -> sheet -> {
        await(thinking);
        return Plan.of(sheet.end(), part -> new Missing(false, "not wanted", null));
    });

    private static Plans plans(Plans.Versions versions) {
        return new Plans(new Rules(Mill.load()), versions, new Runs(0.02, 30));
    }

    @Test
    void fourAtOnceAndTheFifthIsToldToWait() {
        List<Plans.OnePlan> four = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            four.add(plans.start(Version.TEAM, "a party", SIXTY));
        }
        assertThatExceptionOfType(Plans.TooManyException.class).isThrownBy(() -> plans.start(Version.TEAM, "a fifth", SIXTY));
        thinking.countDown();
        four.forEach(PlansTest::ended);
        ended(plans.start(Version.TEAM, "a fifth", SIXTY));
        assertThat(plans.find(four.getFirst().id())).as("a finished one can still be read").isPresent();
        assertThat(plans.find("plan-x")).isEmpty();
    }

    /** Somebody is about to start the fifth while the fourth is started: it waits for the lock, and is counted. */
    @Test
    void theFifthIsCountedAlsoWhenItComesAtTheSameMoment() throws Exception {
        FutureTask<Plans.OnePlan> fifth = new FutureTask<>(() -> plans.start(Version.TEAM, "a fifth", SIXTY));
        Thread other = new Thread(fifth);
        synchronized (plans) {
            other.start();
            while (other.getState() != Thread.State.BLOCKED && other.isAlive()) {
                Thread.onSpinWait();
            }
            for (int i = 0; i < 4; i++) {
                plans.start(Version.TEAM, "a party", SIXTY);
            }
        }
        assertThatThrownBy(() -> fifth.get(10, TimeUnit.SECONDS)).hasCauseInstanceOf(Plans.TooManyException.class);
        thinking.countDown();
    }

    @Test
    void sheCanWriteUntilItEnds() {
        Plans.OnePlan plan = plans.start(Version.TEAM, "a party", SIXTY);
        plans.customerWrites(plan, "and a cake", form -> form);
        assertThat(plan.newestLetter().lastMessage()).isEqualTo("and a cake");
        assertThat(plan.end()).isEmpty();
        thinking.countDown();
        ended(plan);
        assertThatIllegalStateException().isThrownBy(() -> plans.customerWrites(plan, "too late", form -> form));
    }

    /** Nobody else would ever learn what it was: the log says so, without the words, which may be hers. */
    @Test
    void aMistakeOfOursEndsThePlanAndStandsInTheLog(CapturedOutput output) {
        Plans broken = plans((version, run, onTheWay) -> sheet -> {
            throw new AssertionError("Tamsin wrote MARKER");
        });
        Plans.OnePlan plan = broken.start(Version.TEAM, "a party", SIXTY);
        assertThat(ended(plan).missing().values()).hasSize(3).allMatch(missing -> missing.wanted()
                && missing.reason().equals("the plan stopped: a mistake in the program"));
        assertThat(output.getAll()).contains("a mistake of ours: java.lang.AssertionError at ", "PlansTest")
                .doesNotContain("MARKER");

        assertThat(Calls.<String>ask(() -> {
            throw new IllegalStateException("Tamsin wrote MARKER");
        }, why -> why)).isEqualTo("a mistake in the program");
        assertThat(output.getAll()).contains("a mistake of ours: java.lang.IllegalStateException at ").doesNotContain("MARKER");
    }

    /** A plan that can't even be begun doesn't take one of the four places for good. */
    @Test
    void aVersionThatCannotBeBuiltLeavesNoPlanBehind() {
        Plans unbuildable = plans((version, run, onTheWay) -> {
            throw new IllegalStateException("no such version");
        });
        for (int i = 0; i < 6; i++) {
            assertThatIllegalStateException().isThrownBy(() -> unbuildable.start(Version.TEAM, "a party", SIXTY));
        }
    }

    private static Plan ended(Plans.OnePlan plan) {
        long until = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (plan.end().isEmpty() && System.nanoTime() < until) {
            Thread.onSpinWait();
        }
        return plan.end().orElseThrow().plan();
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(20, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }
}
