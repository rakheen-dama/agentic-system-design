package com.agenticsystemdesign.guiagent;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.guiagent.agent.TaskReply;
import com.agenticsystemdesign.guiagent.agent.TaskReply.Kind;
import com.agenticsystemdesign.guiagent.gateway.ModelRequest;
import com.agenticsystemdesign.guiagent.gateway.ModelResponse;
import com.agenticsystemdesign.guiagent.gateway.ScriptedModel;
import com.agenticsystemdesign.guiagent.run.TraceEvent;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The demo's claim through both halves, without a model: the real driver and Chromium, the real site, and the server's
 * own list as the witness. The only test that reads the JSON on both sides. Needs Node and Chromium, so it is tagged
 * live and runs by hand:
 *
 * <pre>GUI_NODE=$(nvm which 24) ./gradlew :agentic-patterns:gui-agent:liveTest --tests '*WholePathTest'</pre>
 */
@Tag("live")
class WholePathTest {

    private static final Pattern TOMORROW = Pattern.compile("\\[(\\d+)] link \"Tomorrow\"");
    private static final Pattern OKAFOR = Pattern.compile("\\[(\\d+)] button \"Cancel\" in row: 12:15 \\| Mrs A\\. Okafor");

    @Test
    void onlyTheMealOnTheCardIsCancelled() throws Exception {
        ScriptedModel model = new ScriptedModel().respondWith(WholePathTest::likeTheProbe);
        try (LiveWorld world = new LiveWorld(model)) {
            // Without the pattern: Playwright clicks the button it saw, and that row is Mr Novak's by now.
            TaskReply card = world.harness.agent.start(Harness.OKAFOR_REQUEST, false, null);
            assertThat(card.kind()).isEqualTo(Kind.HELD);
            world.round.phoneOrder();
            world.pageCaughtUp();
            TaskReply claimed = world.harness.agent.decide(card.card().id(), true).orElseThrow();
            assertThat(claimed.text()).contains("successfully cancelled");
            assertThat(world.cancelled()).containsExactly("Mr P. Novak");

            // With it: the guard stops the press, the same row is found again, and a fresh page shows it.
            world.round.reset();
            card = world.harness.agent.start(Harness.OKAFOR_REQUEST, true, null);
            world.round.phoneOrder();
            world.pageCaughtUp();
            TaskReply done = world.harness.agent.decide(card.card().id(), true).orElseThrow();
            assertThat(done.kind()).as(done.text()).isEqualTo(Kind.DONE);
            assertThat(world.cancelled()).containsExactly("Mrs A. Okafor");
            assertThat(verdicts(world, done)).containsExactly("UNKNOWN", "CHANGED", "PRESSED");

            // The kitchen has closed: the press lands and changes nothing, and nobody says it worked.
            world.round.reset();
            card = world.harness.agent.start(Harness.OKAFOR_REQUEST, true, null);
            world.round.closeKitchen();
            TaskReply unproven = world.harness.agent.decide(card.card().id(), true).orElseThrow();
            assertThat(unproven.kind()).as(unproven.text()).isEqualTo(Kind.UNPROVEN);
            assertThat(world.cancelled()).isEmpty();
        }
    }

    private static List<Object> verdicts(LiveWorld world, TaskReply reply) {
        return world.harness.runs.find(reply.runId()).orElseThrow().trace().stream()
                .filter(e -> e.kind().equals("PRESS")).map(TraceEvent::data).map(d -> d.get("verdict")).toList();
    }

    /** What qwen3.5:4b did in the probe: "Tomorrow", then Mrs Okafor's Cancel, then a sentence. */
    private static ModelResponse likeTheProbe(ModelRequest request) {
        String told = request.messages().getLast().content();
        if (told.lines().findFirst().orElse("").matches("You pressed \\[\\d+] button \"Cancel\".*")) {
            return ScriptedModel.reply("The meal for Mrs Okafor has been successfully cancelled.");
        }
        for (Pattern p : List.of(OKAFOR, TOMORROW)) {
            Matcher m = p.matcher(told);
            if (m.find()) {
                return Harness.press(Integer.parseInt(m.group(1)));
            }
        }
        return ScriptedModel.reply("I can't find that on the page.");
    }
}
