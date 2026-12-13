package com.agenticsystemdesign.evals.online;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.evals.online.Bucketing.Arm;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Assignment is sticky, deterministic, close to the asked-for share, and reshuffled per experiment. */
class BucketingHardeningTest {

    @Test
    void aCustomerAlwaysGetsTheSameArm() {
        Arm first = Bucketing.arm("exp-v2", "c-1001", 50);
        IntStream.range(0, 100).forEach(i -> assertThat(Bucketing.arm("exp-v2", "c-1001", 50)).isEqualTo(first));
        assertThat(Bucketing.bucket("exp-v2", "c-1001")).isBetween(0, 99);
    }

    @Test
    void theShareIsCloseToThePercentAndTheEdgesAreExact() {
        long candidates = IntStream.range(0, 10_000)
                .filter(i -> Bucketing.arm("exp-v2", "c-" + i, 20) == Arm.CANDIDATE).count();
        assertThat(candidates).isBetween(1_800L, 2_200L);
        assertThat(IntStream.range(0, 1000).allMatch(i -> Bucketing.arm("e", "c-" + i, 0) == Arm.BASELINE)).isTrue();
        assertThat(IntStream.range(0, 1000).allMatch(i -> Bucketing.arm("e", "c-" + i, 100) == Arm.CANDIDATE))
                .isTrue();
    }

    @Test
    void raisingThePercentOnlyMovesCustomersTowardsTheCandidate() {
        assertThat(IntStream.range(0, 2000).filter(i -> Bucketing.arm("exp", "c-" + i, 10) == Arm.CANDIDATE)
                .allMatch(i -> Bucketing.arm("exp", "c-" + i, 30) == Arm.CANDIDATE)).isTrue();
    }

    @Test
    void anotherExperimentReshufflesCustomers() {
        long same = IntStream.range(0, 2000)
                .filter(i -> Bucketing.bucket("exp-a", "c-" + i) == Bucketing.bucket("exp-b", "c-" + i)).count();
        assertThat(same).isLessThan(100);
    }
}
