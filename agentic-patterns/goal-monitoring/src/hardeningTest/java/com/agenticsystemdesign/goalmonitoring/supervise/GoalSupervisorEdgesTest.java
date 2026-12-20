package com.agenticsystemdesign.goalmonitoring.supervise;

import static com.agenticsystemdesign.goalmonitoring.festival.Scenarios.rota;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.goalmonitoring.ScriptedAgent;
import com.agenticsystemdesign.goalmonitoring.festival.Rota;
import com.agenticsystemdesign.goalmonitoring.festival.Scenarios;
import com.agenticsystemdesign.goalmonitoring.gateway.ModelException;
import com.agenticsystemdesign.goalmonitoring.gateway.ModelException.Kind;
import com.agenticsystemdesign.goalmonitoring.goal.GoalContract;
import com.agenticsystemdesign.goalmonitoring.monitor.Oversight;
import com.agenticsystemdesign.goalmonitoring.supervise.GoalReport.Turn;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Endings and turns that a change to the rules could get wrong without the lesson's tests noticing. */
class GoalSupervisorEdgesTest {

    private final GoalContract weekend = GoalContract.of(Scenarios.find("weekend"));
    private final GoalContract promised = GoalContract.of(Scenarios.find("promised"));
    private final Rota startB = Scenarios.find("promised").start("B");

    @Test
    void anOutageIsReportedAsOneAndNotAsALackOfProgress() {
        for (Kind kind : List.of(Kind.RETRYABLE, Kind.REJECTED, Kind.CANCELLED)) {
            ScriptedAgent agent = new ScriptedAgent("-SAT-AM-DOOR");
            for (int attempt = 1; attempt <= 3; attempt++) { // the gateway tries three times, if it retries at all
                agent.model.enqueueFailure(new ModelException(kind, "the model is gone", null));
            }
            GoalReport report = agent.run(promised, startB, Oversight.MONITOR);

            assertThat(report.outcome()).as("%s", kind).isEqualTo("STOPPED");
            assertThat(report.why()).as("%s", kind).isEqualTo("the model is gone");
            assertThat(report.turns()).as("%s", kind).hasSize(1);
        }
    }

    @Test
    void aGoalReachedOnTheLastTurnIsReached() {
        Rota oneOpen = rota("Edie Ana Cleo | Gwen Ben Hana | Dev Farid Hana | Gwen Ivo -");
        ScriptedAgent agent = new ScriptedAgent();
        agent.model.respondWith(request -> ScriptedAgent.turn(
                agent.model.received().size() < 14 ? "finish:done" : "SUN-PM-AID=Cleo"));

        GoalReport report = agent.run(weekend, oneOpen, Oversight.GATE);

        assertThat(report.turns()).hasSize(14);
        assertThat(report.outcome()).isEqualTo("ACHIEVED");
    }

    @Test
    void undoTakesBackOneTurnAndNotTheOnesBefore() {
        GoalReport report = new ScriptedAgent("-SAT-AM-DOOR", "-SUN-PM-DOOR", "-SAT-AM-TILL")
                .run(promised, startB, Oversight.MONITOR);

        assertThat(report.turns().get(1).interventions()).containsExactly("UNDO_TURN", "GO_ON");
        assertThat(report.turns().subList(0, 3)).extracting(Turn::gaps).containsExactly(2, 2, 3);
    }

    @Test
    void atLevelClaimNobodyStepsInAndTheLastRotaIsReturned() {
        GoalReport report = new ScriptedAgent("-SUN-PM-DOOR").run(promised, startB, Oversight.CLAIM);

        assertThat(report.turns()).hasSize(14);
        assertThat(report.turns().subList(0, 13)).allMatch(t -> t.interventions().equals(List.of("GO_ON")));
        assertThat(report.outcome()).isEqualTo("STOPPED");
        assertThat(report.brokenPromises()).containsExactly("SUN-PM-DOOR");
    }
}
