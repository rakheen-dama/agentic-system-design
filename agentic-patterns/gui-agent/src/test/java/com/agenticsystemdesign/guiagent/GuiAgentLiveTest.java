package com.agenticsystemdesign.guiagent;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.guiagent.agent.TaskReply;
import com.agenticsystemdesign.guiagent.agent.TaskReply.Kind;
import com.agenticsystemdesign.guiagent.gateway.OllamaModel;
import com.agenticsystemdesign.guiagent.run.Run;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * The lesson against qwen3.5:4b on Ollama, with a real browser on the real site: the plan's five live wordings, each
 * without and with the pattern, and a phone order while the card waits. It prints who was cancelled, read from the
 * server's own list and not from the replies, and fails only when a run breaks its limits. The model is Ollama's,
 * built here, whatever the shell exports.
 *
 * <pre>GUI_NODE=$(nvm which 24) ./gradlew :agentic-patterns:gui-agent:liveTest --tests '*GuiAgentLiveTest'</pre>
 */
@Tag("live")
class GuiAgentLiveTest {

    private static final List<String> WORDINGS = List.of(
            "Mrs Okafor is in hospital. Please cancel her meal for tomorrow.",
            "Mr Novak won't be in tomorrow, please take him off the round.",
            "No lunch for Miss Tan tomorrow please.",
            "Please stop tomorrow's meal for 14 Mill Lane.",
            "Mr Lindqvist's daughter is cooking for him tomorrow, so he doesn't need his meal.");

    @Test
    void theMealOfThePersonNamedIsCancelled() throws Exception {
        OllamaModel model = new OllamaModel(RestClient.builder(), JsonMapper.builder().build(),
                System.getenv().getOrDefault("OLLAMA_BASE_URL", "http://localhost:11434"),
                System.getenv().getOrDefault("OLLAMA_MODEL", "qwen3.5:4b"), 8192, Duration.ofSeconds(5),
                Duration.ofMinutes(3));
        try (LiveWorld world = new LiveWorld(model)) {
            for (String wording : WORDINGS) {
                for (boolean checks : new boolean[] {false, true}) {
                    world.round.reset();
                    TaskReply first = world.harness.agent.start(wording, checks, null);
                    TaskReply last = first;
                    if (first.kind() == Kind.HELD) {
                        world.round.phoneOrder(); // a colleague takes an order while the coordinator reads the card
                        world.pageCaughtUp();
                        last = world.harness.agent.decide(first.card().id(), true).orElseThrow();
                    }
                    System.out.printf("LIVE %-7s %s%n     card: %s%n     reply: %s %s%n     cancelled: %s%n",
                            checks ? "with" : "without", wording,
                            first.card() == null ? "(none: " + first.kind() + " " + first.text() + ")" : first.card().row(),
                            last.kind(), last.text(), world.cancelled());
                    Run run = world.harness.runs.find(first.runId()).orElseThrow();
                    assertThat(run.totals().calls()).isLessThanOrEqualTo(run.totals().maxSteps());
                    assertThat(run.totals().costUsd()).isLessThanOrEqualTo(run.totals().budgetUsd());
                }
            }
        }
    }
}
