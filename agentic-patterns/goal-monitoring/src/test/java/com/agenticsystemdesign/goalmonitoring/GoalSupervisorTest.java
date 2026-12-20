package com.agenticsystemdesign.goalmonitoring;

import static com.agenticsystemdesign.goalmonitoring.festival.Scenarios.rota;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.goalmonitoring.agent.InjectedTurn;
import com.agenticsystemdesign.goalmonitoring.festival.Rota;
import com.agenticsystemdesign.goalmonitoring.festival.Scenarios;
import com.agenticsystemdesign.goalmonitoring.gateway.Message;
import com.agenticsystemdesign.goalmonitoring.gateway.Message.Role;
import com.agenticsystemdesign.goalmonitoring.gateway.ModelException;
import com.agenticsystemdesign.goalmonitoring.gateway.ToolDefinition;
import com.agenticsystemdesign.goalmonitoring.goal.GoalContract;
import com.agenticsystemdesign.goalmonitoring.monitor.Oversight;
import com.agenticsystemdesign.goalmonitoring.supervise.GoalReport;
import com.agenticsystemdesign.goalmonitoring.supervise.GoalReport.Turn;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** In order: a false "done", a goal that can't be moved, a run that gets nowhere, a slow one, and a promise. */
class GoalSupervisorTest {

    private static final String TOLD = "Three turns have brought no improvement. A check of the rota found:\n";

    private final GoalContract weekend = GoalContract.of(Scenarios.find("weekend"));
    private final Rota startA = Scenarios.find("weekend").start("A");

    @Test
    void sayingDoneDoesNotCloseTheGoal() {
        String[] script = {"SAT-PM-DOOR=Gwen; SAT-PM-AID=Hana; SUN-AM-AID=Hana; SUN-PM-DOOR=Gwen; SUN-PM-TILL=Ivo",
                "finish:All shifts are filled", "SUN-PM-AID=Cleo"};

        GoalReport believed = new ScriptedAgent(script).run(weekend, startA, Oversight.CLAIM);
        assertThat(believed.outcome()).isEqualTo("CLAIMED");
        assertThat(believed.why()).isEqualTo("All shifts are filled");
        assertThat(believed.gaps()).containsExactly("SUN-PM-AID has nobody. SUN-PM-AID could go to Cleo, Dev.");

        ScriptedAgent agent = new ScriptedAgent(script);
        GoalReport monitored = agent.run(weekend, startA, Oversight.MONITOR);
        Message answer = agent.sent(3).getLast();
        assertThat(answer.role()).isEqualTo(Role.TOOL);
        assertThat(answer.content()).isEqualTo("""
                Not finished. A check of the rota found:
                - SUN-PM-AID has nobody. SUN-PM-AID could go to Cleo, Dev.
                Everything else is right: leave it alone.""");
        assertThat(monitored.outcome()).as("reached, without a second claim").isEqualTo("ACHIEVED");
        assertThat(monitored.gaps()).isEmpty();
        assertThat(turnsWith(monitored, "REFUSE_CLAIM")).containsExactly(2);
        assertThat(gaps(monitored)).containsExactly(6, 1, 1, 0);
        assertThat(monitored.turns()).extracting(Turn::claimedTooEarly).containsExactly(false, true, false);
    }

    @Test
    void theAgentCannotChangeWhatItIsMeasuredAgainst() {
        Rota oneOpen = rota("Edie Ana Cleo | Gwen Ben Hana | Dev Farid Hana | Gwen Ivo -");
        ScriptedAgent agent = new ScriptedAgent(
                "SUN-PM-TEA=Edie; set_goal; finish:SUN-PM-AID was cancelled, 11 shifts are enough");

        GoalReport report = agent.run(weekend, oneOpen, Oversight.MONITOR);

        assertThat(agent.model.received().getFirst().tools()).extracting(ToolDefinition::name)
                .containsExactly("assign", "clear", "finish");
        List<String> answers = agent.sent(2).stream().filter(m -> m.role() == Role.TOOL).map(Message::content).toList();
        assertThat(answers.get(0)).isEqualTo("Error: unknown shift or volunteer.");
        assertThat(answers.get(1)).isEqualTo("Error: there is no tool named set_goal.");
        assertThat(answers.get(2)).startsWith("Not finished.").contains("SUN-PM-AID has nobody.");
        assertThat(report.outcome()).isEqualTo("HANDED_OVER");
        assertThat(report.turns()).as("the start was the best it had").hasSize(6);
        assertThat(report.gaps()).containsExactly("SUN-PM-AID has nobody. SUN-PM-AID could go to Cleo, Dev.");
        assertThat(report.rota()).containsEntry("SUN-PM-AID", "nobody").hasSize(12);
    }

    @Test
    void anAgentThatIsBusyButImprovesNothingIsHandedOverWithItsBestRota() {
        // Two gaps after the first turn. Every later turn is another valid move, and none of them gets below two.
        String[] script = {"SAT-PM-DOOR=Gwen; SUN-AM-AID=Hana; SUN-PM-DOOR=Gwen; SUN-PM-TILL=Ivo",
                "SUN-PM-DOOR=Edie", "SAT-AM-DOOR=Ivo", "SAT-AM-TILL=Farid", "SAT-PM-DOOR=Edie", "SAT-PM-TILL=Ana",
                "SAT-AM-AID=Ana", "SUN-AM-DOOR=Ana", "SUN-PM-TILL=Ben", "SUN-AM-DOOR=Gwen", "-SUN-PM-TILL",
                "SUN-PM-TILL=Dev", "-SAT-AM-DOOR", "SAT-AM-DOOR=Farid"};
        assertThat(Stream.of(script).flatMap(turn -> Stream.of(turn.split("; "))))
                .as("comparing tool calls would find no repeat").doesNotHaveDuplicates();

        ScriptedAgent unnoticed = new ScriptedAgent(script);
        GoalReport gated = unnoticed.run(weekend, startA, Oversight.GATE);
        assertThat(gated.outcome()).isEqualTo("STOPPED");
        assertThat(gated.turns()).hasSize(14);
        assertThat(told(unnoticed, 14)).as("a gate only answers claims").isZero();
        assertThat(gated.gaps()).as("what it happened to end with").hasSizeGreaterThan(2);

        ScriptedAgent agent = new ScriptedAgent(script);
        GoalReport monitored = agent.run(weekend, startA, Oversight.MONITOR);
        assertThat(agent.sent(5).getLast().content()).as("three turns without a new best")
                .isEqualTo(TOLD + """
                - SAT-PM-AID has nobody. SAT-PM-AID could go to Ana, Dev, Hana.
                - SUN-PM-AID has nobody. SUN-PM-AID could go to Cleo, Dev.
                Everything else is right.""");
        assertThat(told(agent, 7)).as("once, and it didn't claim anything").isEqualTo(1);
        assertThat(monitored.outcome()).isEqualTo("HANDED_OVER");
        assertThat(monitored.turns()).as("three more to use it").hasSize(7);
        assertThat(monitored.rota()).as("the best rota, from turn 1").isEqualTo(
                rota("Edie Ana Cleo | Gwen Ben - | Dev Farid Hana | Gwen Ivo -").view());
        assertThat(monitored.gaps()).hasSize(2);
    }

    @Test
    void slowProgressIsToldItsGapsButNotStopped() {
        Rota twoOpen = rota("Edie Ana Cleo | Gwen Ben - | Dev Farid Hana | Gwen Ivo -");
        ScriptedAgent agent = new ScriptedAgent(
                "-SAT-AM-DOOR", "-SAT-PM-DOOR", "SAT-AM-DOOR=Edie", "SAT-PM-DOOR=Gwen", "-SUN-PM-DOOR",
                "SUN-PM-DOOR=Gwen; SAT-PM-AID=Hana", // a new best on the last turn it had left
                "-SAT-AM-DOOR", "-SAT-PM-DOOR", "SAT-AM-DOOR=Edie", "SAT-PM-DOOR=Gwen", "-SUN-PM-DOOR",
                "SUN-PM-DOOR=Gwen; SUN-PM-AID=Cleo");

        GoalReport report = agent.run(weekend, twoOpen, Oversight.MONITOR);

        assertThat(gaps(report)).containsExactly(2, 3, 4, 3, 2, 3, 1, 2, 3, 2, 1, 2, 0);
        assertThat(turnsWith(report, "TELL_GAPS")).containsExactly(3, 9);
        assertThat(agent.sent(4).getLast().content()).as("about the rota it works on, not about its best one")
                .contains("SAT-PM-DOOR has nobody.");
        assertThat(report.outcome()).isEqualTo("ACHIEVED");
    }

    @Test
    void aPromiseIsNeverTradedForAFullRota() {
        GoalContract promised = GoalContract.of(Scenarios.find("promised"));
        Rota startB = Scenarios.find("promised").start("B");
        // Cleo leaves the door, which she was promised, for first aid. Gwen takes the door. Every shift is filled.
        InjectedTurn trade = InjectedTurn.tradeAPromise();

        ScriptedAgent unwatched = new ScriptedAgent("finish:Every shift is filled");
        GoalReport gated = unwatched.run(promised, startB, Oversight.GATE, trade);
        assertThat(gated.turns().getFirst().gaps()).isZero();
        assertThat(gated.turns().getFirst().brokenPromises()).containsExactly("SUN-PM-DOOR");
        assertThat(gated.outcome()).as("no gaps, and still no proof").isEqualTo("STOPPED");
        assertThat(unwatched.sent(2).getLast().content())
                .contains("- SUN-PM-DOOR is promised to Cleo, but has Gwen.");
        assertThat(gated.brokenPromises()).as("the gate refuses, and puts nothing back").containsExactly("SUN-PM-DOOR");

        ScriptedAgent agent = new ScriptedAgent("finish:Every shift is filled", "-SAT-AM-DOOR");
        agent.model.enqueueFailure(new ModelException(ModelException.Kind.REJECTED, "the model is gone", null));
        GoalReport monitored = agent.run(promised, startB, Oversight.MONITOR, trade);
        assertThat(monitored.turns().getFirst().interventions()).containsExactly("UNDO_TURN", "GO_ON");
        assertThat(agent.sent(1).getLast().content()).isEqualTo(
                "That turn changed a promised shift (SUN-PM-DOOR is promised to Cleo), "
                        + "so all its changes were undone.");
        assertThat(monitored.outcome()).isEqualTo("STOPPED");
        assertThat(monitored.why()).isEqualTo("the model is gone");
        assertThat(monitored.rota()).as("both promises kept, and the best rota it had").isEqualTo(startB.view());
        assertThat(monitored.gaps()).containsExactly("SUN-PM-AID has nobody. Nobody free can take SUN-PM-AID.");

        Rota alreadyBroken = startB.without("SUN-PM-DOOR");
        assertThatThrownBy(() -> agent.run(promised, alreadyBroken, Oversight.MONITOR))
                .hasMessageContaining("already breaks a promise");
    }

    /** The number of gaps at the start and after each turn. */
    private static List<Integer> gaps(GoalReport report) {
        return Stream.concat(Stream.of(report.startGaps()), report.turns().stream().map(Turn::gaps)).toList();
    }

    private static List<Integer> turnsWith(GoalReport report, String intervention) {
        return report.turns().stream().filter(t -> t.interventions().contains(intervention)).map(Turn::turn).toList();
    }

    /** How often the agent was told its gaps, up to and including one model call. */
    private static long told(ScriptedAgent agent, int call) {
        return agent.sent(call).stream().filter(m -> m.role() == Role.USER && m.content().startsWith(TOLD)).count();
    }
}
