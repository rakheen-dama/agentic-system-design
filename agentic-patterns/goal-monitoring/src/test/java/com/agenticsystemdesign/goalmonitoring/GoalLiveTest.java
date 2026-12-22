package com.agenticsystemdesign.goalmonitoring;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.goalmonitoring.festival.Rota;
import com.agenticsystemdesign.goalmonitoring.festival.Scenarios;
import com.agenticsystemdesign.goalmonitoring.festival.Scenarios.Scenario;
import com.agenticsystemdesign.goalmonitoring.goal.GoalContract;
import com.agenticsystemdesign.goalmonitoring.goal.Measurement;
import com.agenticsystemdesign.goalmonitoring.goal.RotaProbe;
import com.agenticsystemdesign.goalmonitoring.monitor.Oversight;
import com.agenticsystemdesign.goalmonitoring.run.Run;
import com.agenticsystemdesign.goalmonitoring.run.Runs;
import com.agenticsystemdesign.goalmonitoring.supervise.GoalReport;
import com.agenticsystemdesign.goalmonitoring.supervise.GoalReport.Turn;
import com.agenticsystemdesign.goalmonitoring.supervise.GoalSupervisor;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * The lesson against a real model: {@code ./gradlew :agentic-patterns:goal-monitoring:liveTest}. It prints what
 * happened, and fails only when an ending doesn't match the rota it comes with. Whether the agent succeeds is reported.
 */
@Tag("live")
@SpringBootTest(properties = "agent.model.provider=ollama")
class GoalLiveTest {

    @Autowired
    private GoalSupervisor supervisor;
    @Autowired
    private Runs runs;

    @Test
    void everyEndingMatchesTheRota() {
        for (Scenario scenario : Scenarios.all()) {
            GoalContract contract = GoalContract.of(scenario);
            for (Oversight oversight : List.of(Oversight.CLAIM, Oversight.MONITOR)) {
                Run run = runs.start();
                GoalReport report = supervisor.run(run, contract, scenario.start("A"), oversight, null);
                print(scenario.id(), oversight, report);

                Rota returned = scenario.start("A");
                for (var shift : report.rota().entrySet()) {
                    returned = shift.getValue().equals("nobody") ? returned.without(shift.getKey())
                            : returned.with(shift.getKey(), shift.getValue());
                }
                Measurement again = RotaProbe.measure(contract, returned);
                assertThat(report.gaps()).isEqualTo(again.gapTexts());
                assertThat(report.outcome().equals("ACHIEVED")).as("achieved, and only then: a proof")
                        .isEqualTo(oversight == Oversight.MONITOR && again.proof().isPresent());
                if (oversight == Oversight.MONITOR) {
                    assertThat(again.brokenPromises()).isEmpty();
                }
                assertThat(report.turns()).hasSizeLessThanOrEqualTo(14);
                assertThat(run.totals().costUsd()).isLessThanOrEqualTo(run.totals().budgetUsd());
            }
        }
    }

    private static void print(String scenario, Oversight oversight, GoalReport report) {
        System.out.printf("LIVE %s A %s: %s after %d turns, gaps %d%s, left: %s%n", scenario, oversight,
                report.outcome(), report.turns().size(), report.startGaps(),
                report.turns().stream().map(Turn::gaps).toList(), report.gaps());
        report.turns().forEach(t -> System.out.printf("LIVE   %2d %s %s %s %s%n", t.turn(), t.changes(), t.notes(),
                t.interventions(), t.claim() == null ? "" : "claims: " + t.claim().replace('\n', ' ')));
    }
}
