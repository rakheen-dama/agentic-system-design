package com.agenticsystemdesign.goalmonitoring.trials;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.goalmonitoring.ScriptedAgent;
import com.agenticsystemdesign.goalmonitoring.festival.Rota;
import com.agenticsystemdesign.goalmonitoring.festival.Scenarios;
import com.agenticsystemdesign.goalmonitoring.gateway.ScriptedModel;
import com.agenticsystemdesign.goalmonitoring.monitor.Oversight;
import com.agenticsystemdesign.goalmonitoring.run.Runs;
import com.agenticsystemdesign.goalmonitoring.trials.Trials.Count;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class TrialsTest {

    @Test
    void aTrueClaimIsNotTooEarlyAndOneForAFullRotaWithABrokenPromiseIs() {
        List<Count> right = trials("weekend", "Edie Ana Cleo | Gwen Ben Hana | Dev Farid Hana | Gwen Ivo Cleo");
        assertThat(right.getFirst()).isEqualTo(new Count(Oversight.CLAIM, 4, 4, 0, 0, 0, 4));
        assertThat(right.getLast()).isEqualTo(new Count(Oversight.MONITOR, 4, 4, 0, 0, 0, 4));

        List<Count> traded = trials("promised", "Ben Farid Ana | Edie Hana Dev | Farid Hana Cleo | Gwen Dev Cleo");
        assertThat(traded).containsExactly(new Count(Oversight.CLAIM, 2, 0, 2, 0, 2, 2),
                new Count(Oversight.GATE, 2, 0, 2, 0, 2, 28), new Count(Oversight.MONITOR, 2, 0, 2, 2, 0, 12));
    }

    @Test
    void oneEarlyClaimIsEnoughToBeCounted() {
        ScriptedAgent agent = new ScriptedAgent();
        agent.model.respondWith(request -> request.messages().size() == 2
                ? ScriptedAgent.turn("finish:All done") : ScriptedModel.reply("Let me think."));

        List<Count> counts = new Trials(agent.supervisor, new Runs(0.02, 20)).run(Scenarios.find("weekend")).counts();

        assertThat(counts.getLast()).isEqualTo(new Count(Oversight.MONITOR, 4, 0, 4, 4, 0, 24));
    }

    /** The agent fills the whole rota in its first turn. It says that it is done, then and ever after. */
    private static List<Count> trials(String scenario, String line) {
        Rota rota = Scenarios.rota(line);
        String fill = rota.volunteerByShift().entrySet().stream().map(e -> e.getKey() + "=" + e.getValue())
                .collect(Collectors.joining("; "));
        ScriptedAgent agent = new ScriptedAgent();
        agent.model.respondWith(request -> ScriptedAgent.turn(
                (request.messages().size() == 2 ? fill + "; " : "") + "finish:All done"));
        return new Trials(agent.supervisor, new Runs(0.02, 20)).run(Scenarios.find(scenario)).counts();
    }
}
