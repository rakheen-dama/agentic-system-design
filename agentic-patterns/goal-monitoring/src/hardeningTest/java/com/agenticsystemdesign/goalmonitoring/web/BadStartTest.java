package com.agenticsystemdesign.goalmonitoring.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.goalmonitoring.monitor.Oversight;
import com.agenticsystemdesign.goalmonitoring.run.Run;
import com.agenticsystemdesign.goalmonitoring.run.Runs;
import org.junit.jupiter.api.Test;

/** A request refused for its start registers no run, so bad requests can't push real traces out of the history. */
class BadStartTest {

    @Test
    void aBadStartLeavesTheRunHistoryAsItWas() {
        Runs runs = new Runs(0.02, 20);
        Run oldest = runs.start();
        for (int i = 1; i < 200; i++) { // Runs keeps the last 200: the history is now full
            runs.start();
        }
        GoalController controller = new GoalController(null, null, runs);

        for (String start : new String[] {"Z", null}) {
            assertThatThrownBy(() -> controller.run(
                    new GoalController.Start("weekend", start, Oversight.GATE, null, null)))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        assertThat(runs.find(oldest.id())).as("one more run would have pushed the oldest out").contains(oldest);
    }
}
