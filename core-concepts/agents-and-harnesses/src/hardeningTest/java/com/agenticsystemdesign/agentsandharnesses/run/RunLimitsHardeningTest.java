package com.agenticsystemdesign.agentsandharnesses.run;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.agentsandharnesses.contracts.Findings;
import com.agenticsystemdesign.agentsandharnesses.contracts.Limits;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunOutcome;
import com.agenticsystemdesign.agentsandharnesses.run.RunLimits.Repeat;
import com.agenticsystemdesign.agentsandharnesses.run.RunLimits.Stop;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The stop rules on their own: pure functions, so what a workflow decides on replay is what it decided live. */
class RunLimitsHardeningTest {

    private final RunLimits limits = new RunLimits(new Limits(20, 180, 240, 0.50, 3, 5, 3, 1024));

    @Test
    void theTurnCapAndTheBudgetAreCheckedBeforeEveryTurn() {
        assertThat(limits.beforeTurn(19, 0.10)).isEmpty();
        assertThat(limits.beforeTurn(20, 0.10)).contains(Stop.TURN_CAP);
        assertThat(limits.beforeTurn(3, 0.50)).contains(Stop.BUDGET);

        // The next call may spend everything that is left, and nothing more.
        assertThat(limits.allowance(0.35)).isCloseTo(0.15, org.assertj.core.data.Offset.offset(1e-9));
        assertThat(limits.allowance(0.70)).isZero();

        assertThat(Stop.BUDGET.status()).isEqualTo(RunOutcome.Status.BUDGET);
        assertThat(Stop.REPEATS.status()).isEqualTo(RunOutcome.Status.INCOMPLETE);
        assertThat(Stop.HARD_DEADLINE.status()).isEqualTo(RunOutcome.Status.INCOMPLETE);
    }

    @Test
    void aRepeatIsTheSameResultOnTheSameWorkspace() {
        assertThat(limits.repeat(2)).isEqualTo(Repeat.NONE);
        assertThat(limits.repeat(3)).isEqualTo(Repeat.NUDGE);
        assertThat(limits.repeat(4)).isEqualTo(Repeat.NUDGE);
        assertThat(limits.repeat(5)).isEqualTo(Repeat.STOP);

        // The same test output after an edit is progress: the key carries the workspace version.
        assertThat(RunLimits.repeatKey("run_tests#abc", 1)).isNotEqualTo(RunLimits.repeatKey("run_tests#abc", 2));
    }

    @Test
    void theRepairLimitCountsFailedCallsInARow() {
        assertThat(limits.repairExhausted(2)).isFalse();
        assertThat(limits.repairExhausted(3)).isTrue();
    }

    @Test
    void aSubagentGetsASliceOfWhatIsLeftAndReturnsFindingsThatFit() {
        assertThat(RunLimits.subagentSlice(0.40, 0.3)).isCloseTo(0.12, org.assertj.core.data.Offset.offset(1e-9));

        Findings findings = RunLimits.capFindings(List.of("old note", "a newer note", "newest"), "answer", 25);
        assertThat(findings.lastText()).isEqualTo("answer");
        assertThat(findings.notes()).containsExactly("a newer note", "newest");   // the oldest didn't fit
        assertThat(RunLimits.capFindings(List.of("x"), "a".repeat(50), 20).lastText()).hasSize(20);
    }
}
