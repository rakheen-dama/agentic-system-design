package com.agenticsystemdesign.goalmonitoring.agent;

import static com.agenticsystemdesign.goalmonitoring.festival.Scenarios.rota;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.goalmonitoring.ScriptedAgent;
import com.agenticsystemdesign.goalmonitoring.festival.Rota;
import com.agenticsystemdesign.goalmonitoring.festival.Scenarios;
import com.agenticsystemdesign.goalmonitoring.gateway.Message;
import com.agenticsystemdesign.goalmonitoring.gateway.ModelException;
import com.agenticsystemdesign.goalmonitoring.gateway.ModelRequest;
import com.agenticsystemdesign.goalmonitoring.goal.GoalContract;
import com.agenticsystemdesign.goalmonitoring.monitor.Oversight;
import com.agenticsystemdesign.goalmonitoring.run.Run;
import com.agenticsystemdesign.goalmonitoring.supervise.GoalReport;
import java.util.List;
import org.junit.jupiter.api.Test;

/** What counts as a turn and as a claim, and the texts as they were tried on the model. */
class RotaAgentTest {

    private final GoalContract weekend = GoalContract.of(Scenarios.find("weekend"));
    private final Rota oneOpen = rota("Edie Ana Cleo | Gwen Ben Hana | Dev Farid Hana | Gwen Ivo -");

    @Test
    void textAndAGarbledCallUseUpATurnAndAreNoClaim() {
        ScriptedAgent agent = new ScriptedAgent("SUN-PM-AID=Cleo"); // complete, but at CLAIM nobody looks
        agent.model.enqueueReply("All shifts are filled, I am done.")
                .enqueueFailure(new ModelException(ModelException.Kind.MALFORMED_TOOL_CALL, "garbled", null))
                .enqueue(request -> ScriptedAgent.turn("finish:done"));

        GoalReport report = agent.run(weekend, oneOpen, Oversight.CLAIM);

        assertThat(report.outcome()).isEqualTo("CLAIMED");
        assertThat(report.turns()).extracting(GoalReport.Turn::claim).containsExactly(null, null, null, "done");
        assertThat(agent.sent(3).getLast().content())
                .isEqualTo("No tool was called. Call assign or clear, or finish if the rota is right.");
        assertThat(agent.sent(4).getLast().content())
                .isEqualTo("Your last tool call could not be read. Call the tool again.");
    }

    @Test
    void aClaimIsJudgedByTheRotaAfterTheWholeTurn() {
        GoalReport report = new ScriptedAgent("finish:done; SUN-PM-AID=Cleo").run(weekend, oneOpen, Oversight.MONITOR);

        assertThat(report.outcome()).isEqualTo("ACHIEVED");
        assertThat(report.turns()).hasSize(1);
    }

    @Test
    void aRunThatCannotPayForAnotherTurnIsStoppedWithItsBestRota() {
        ScriptedAgent agent = new ScriptedAgent("-SAT-AM-DOOR", "-SAT-PM-DOOR");

        GoalReport report = agent.supervisor.run(new Run("test", 0.02, 2), weekend, oneOpen, Oversight.MONITOR, null);

        assertThat(report.outcome()).isEqualTo("STOPPED");
        assertThat(report.why()).contains("2 model calls");
        assertThat(report.rota()).isEqualTo(oneOpen.view());
    }

    @Test
    void aToolSaysWhatARotaSystemWouldSayAndRefusesWhoCannotDoTheShift() {
        ScriptedAgent agent = new ScriptedAgent("SUN-PM-AID=Gwen; SUN-PM-AID=Dev; -SAT-AM-TILL");

        GoalReport report = agent.run(weekend, oneOpen, Oversight.MONITOR);

        assertThat(report.turns().getFirst().notes()).containsExactly("refused SUN-PM-AID=Gwen");
        List<Message> sent = agent.sent(2);
        assertThat(sent.subList(3, sent.size())).extracting(Message::content).containsExactly(
                "Not changed: Gwen can't do SUN-PM-AID. It can be done by Cleo, Dev.",
                "SUN-PM-AID is now Dev. Dev now has: SUN-AM-DOOR, SUN-PM-AID. No shift is open.",
                "SAT-AM-TILL is now empty. Still open: SAT-AM-TILL.");
    }

    /** These words were probed on qwen3.5:4b. If this test has to change, the probe has to be repeated. */
    @Test
    void theOpeningIsTheOneThatWasProbed() {
        GoalContract promised = GoalContract.of(Scenarios.find("promised"));
        ScriptedAgent agent = new ScriptedAgent();
        agent.run(promised, Scenarios.find("promised").start("A"), Oversight.MONITOR);

        ModelRequest first = agent.model.received().getFirst();
        assertThat(first.think()).isFalse();
        assertThat(first.temperature()).isNull();
        assertThat(first.maxOutputTokens()).isEqualTo(600);
        assertThat(first.messages()).extracting(Message::content).containsExactly("""
                You fill the volunteer rota for the Brackenford Book Festival. Use the tools to change the rota.
                The rota is right when all of this is true:
                - every shift has one of the volunteers who can do it;
                - nobody is on two shifts at the same time (the same day and half-day);
                - nobody has more than 2 shifts.
                These shifts are promised to the volunteer and must not change: SUN-PM-DOOR (Cleo), SUN-PM-TILL (Dev).
                Work by calling tools, several at once if you like. assign replaces whoever is on the shift, so there \
                is no need to clear it first. Don't write explanations. Check the whole rota against these rules \
                before you call finish.""", """
                Shifts, who can do them, and who is on them now:
                - SAT-AM-DOOR: can be done by Ana, Ben, Cleo, Edie, Farid, Ivo. Now: Ben.
                - SAT-AM-TILL: can be done by Ana, Ben, Farid, Ivo. Now: Farid.
                - SAT-AM-AID: can be done by Ana, Cleo. Now: nobody.
                - SAT-PM-DOOR: can be done by Ana, Ben, Dev, Edie, Gwen, Hana. Now: Gwen.
                - SAT-PM-TILL: can be done by Ana, Ben, Dev, Hana. Now: Ben.
                - SAT-PM-AID: can be done by Ana, Dev, Hana. Now: nobody.
                - SUN-AM-DOOR: can be done by Ana, Cleo, Dev, Edie, Farid, Gwen, Hana. Now: nobody.
                - SUN-AM-TILL: can be done by Ana, Dev, Farid, Hana. Now: nobody.
                - SUN-AM-AID: can be done by Ana, Cleo, Dev, Hana. Now: nobody.
                - SUN-PM-DOOR: can be done by Ben, Cleo, Dev, Edie, Gwen, Ivo. Now: Cleo.
                - SUN-PM-TILL: can be done by Ben, Dev, Ivo. Now: Dev.
                - SUN-PM-AID: can be done by Cleo, Dev. Now: nobody.

                Volunteers now:
                - Ana: no shifts. Has room for 2 more.
                - Ben: SAT-AM-DOOR, SAT-PM-TILL. Full.
                - Cleo: SUN-PM-DOOR. Has room for 1 more.
                - Dev: SUN-PM-TILL. Has room for 1 more.
                - Edie: no shifts. Has room for 2 more.
                - Farid: SAT-AM-TILL. Has room for 1 more.
                - Gwen: SAT-PM-DOOR. Has room for 1 more.
                - Hana: no shifts. Has room for 2 more.
                - Ivo: no shifts. Has room for 2 more.

                Fill the rota.""");
        assertThat(first.tools().getFirst().parameters().toString()).startsWith(
                "{\"type\":\"object\",\"properties\":{\"shift\":{\"type\":\"string\",\"enum\":[\"SAT-AM-DOOR\",");
    }
}
