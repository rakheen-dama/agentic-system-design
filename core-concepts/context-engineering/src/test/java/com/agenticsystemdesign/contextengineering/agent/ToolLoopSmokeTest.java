package com.agenticsystemdesign.contextengineering.agent;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.contextengineering.AgentProperties.Price;
import com.agenticsystemdesign.contextengineering.AgentProperties.Retry;
import com.agenticsystemdesign.contextengineering.budget.PriceTable;
import com.agenticsystemdesign.contextengineering.budget.RunBudget;
import com.agenticsystemdesign.contextengineering.gateway.CallObserver;
import com.agenticsystemdesign.contextengineering.gateway.DefaultModelGateway;
import com.agenticsystemdesign.contextengineering.gateway.Message;
import com.agenticsystemdesign.contextengineering.gateway.ModelRequest;
import com.agenticsystemdesign.contextengineering.gateway.ScriptedModel;
import com.agenticsystemdesign.contextengineering.gateway.ToolDefinition;
import com.agenticsystemdesign.contextengineering.tools.Tool;
import com.agenticsystemdesign.contextengineering.tools.ToolContext;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Component 3: deny by default, arguments validated, errors go back to the model, the loop always stops. */
class ToolLoopSmokeTest {

    final ScriptedModel model = new ScriptedModel(8192);
    final List<String> ran = new ArrayList<>();
    final Tool echo = new Tool(new ToolDefinition("echo", "Echo text.", JsonMapper.builder().build().readTree(
            "{\"type\":\"object\",\"properties\":{\"text\":{\"type\":\"string\"}},\"required\":[\"text\"],\"additionalProperties\":false}")),
            (args, ctx) -> {
                ran.add(args.path("text").asString());
                return "echo: " + args.path("text").asString();
            });
    final ToolLoop loop = new ToolLoop(new DefaultModelGateway(model, new RunBudget(1.0, 20),
            new PriceTable(Map.of("scripted", new Price(0.1, 0.5, 0.01, 0.125, "t"))),
            new Retry(1, Duration.ZERO, Duration.ZERO), d -> { }, CallObserver.NONE), 2);
    final ToolContext ctx = new ToolContext("run", "session", "C-1042", SessionOptions.DEFAULTS);

    ToolLoop.Result run(int maxTurns) {
        return loop.run(ModelRequest.of("run", "test", List.of(Message.system("s"), Message.user("u"))),
                () -> List.of(echo), ctx, maxTurns, ToolLoop.ResultFilter.NONE, m -> { });
    }

    @Test
    void aToolOutsideTheToolsetIsRefusedAndNeverRuns() {
        model.enqueueToolCall("delete_everything", "{}").enqueueReply("Sorry, I can't do that.");
        var r = run(4);
        assertThat(r.added()).anySatisfy(m -> assertThat(m.content()).contains("no tool called 'delete_everything'"));
        assertThat(ran).isEmpty();
        assertThat(r.reply()).isEqualTo("Sorry, I can't do that.");
    }

    @Test
    void badArgumentsGoBackToTheModelWhichCanFixThem() {
        model.enqueueToolCall("echo", "{\"txt\": \"hi\"")      // not JSON at all
                .enqueueToolCall("echo", "{\"txt\": \"hi\"}")    // wrong field name
                .enqueueToolCall("echo", "{\"text\": \"hi\"}")   // fixed
                .enqueueReply("done");
        var r = run(6);
        List<String> results = r.added().stream().filter(m -> m.role() == Message.Role.TOOL).map(Message::content)
                .toList();
        assertThat(results.get(0)).contains("not valid JSON");
        assertThat(results.get(1)).contains("missing required argument 'text'", "unknown argument 'txt'");
        assertThat(results.get(2)).isEqualTo("echo: hi");
        assertThat(ran).containsExactly("hi");
        assertThat(r.failedCalls()).isEqualTo(2);
        assertThat(r.handedOver()).isFalse();
    }

    @Test
    void tooManyFailuresInARowHandOverToAPerson() {
        for (int i = 0; i < 3; i++) {
            model.enqueueToolCall("echo", "{}");
        }
        var r = run(6);
        assertThat(r.handedOver()).isTrue();
        assertThat(r.stopReason()).contains("repair limit");
        assertThat(r.reply()).isEqualTo(ToolLoop.HANDOVER);
    }

    /** Review finding: a limit hit inside a tool must not leave a tool call without a result. */
    @Test
    void aLimitHitInsideAToolStillAnswersEveryCallThenGoesUp() {
        Tool exploding = new Tool(echo.definition(), (args, c) -> {
            throw new com.agenticsystemdesign.contextengineering.budget.StepLimitExceededException("run", 1);
        });
        model.enqueue(ScriptedModel.toolCalls(model.call("echo", "{\"text\":\"a\"}"), model.call("echo", "{\"text\":\"b\"}")));
        List<Message> stored = new ArrayList<>();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> loop.run(
                        ModelRequest.of("run", "test", List.of(Message.system("s"), Message.user("u"))),
                        () -> List.of(exploding), ctx, 4, ToolLoop.ResultFilter.NONE, stored::add))
                .isInstanceOf(com.agenticsystemdesign.contextengineering.budget.StepLimitExceededException.class);
        assertThat(stored).extracting(Message::role).containsExactly(Message.Role.ASSISTANT, Message.Role.TOOL,
                Message.Role.TOOL);
        assertThat(stored.get(2).content()).startsWith("ERROR: not completed");
    }

    @Test
    void theLoopStopsAtItsTurnLimit() {
        model.respondWith(req -> ScriptedModel.toolCalls(model.call("echo", "{\"text\":\"again\"}")));
        var r = run(3);
        assertThat(r.turns()).hasSize(3);
        assertThat(r.handedOver()).isTrue();
        assertThat(r.stopReason()).contains("3 model turns");
    }
}
