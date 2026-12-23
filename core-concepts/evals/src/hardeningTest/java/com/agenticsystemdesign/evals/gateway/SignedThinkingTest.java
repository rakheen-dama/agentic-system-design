package com.agenticsystemdesign.evals.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.anthropic.core.ObjectMappers;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * Claude wants its thinking back while a tool loop goes on, and refuses it once anything before it has changed (measured
 * on Haiku 5.5 and Sonnet 5.6, 2026-12-23). So a turn keeps its thinking exactly as long as its past stays the same.
 */
class SignedThinkingTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final List<ToolDefinition> TOOLS = List.of(new ToolDefinition("read", "Read a shelf.",
            JSON.readTree("{\"type\":\"object\",\"properties\":{}}")));

    @Test
    void aLoopThatOnlyGrowsSendsAllItsThinkingBack() {
        List<Message> talk = start("Be brief.");
        step(talk, 1);
        step(talk, 2);
        assertThat(thinkingSent(talk)).containsExactly("sig-1", "sig-2");
        assertThat(body(talk).at("/thinking/type").asText()).isEqualTo("adaptive");
        assertThat(body(talk).at("/messages/1/content/1/id").asText()).isEqualTo("toolu_1");
    }

    @Test
    void afterAnEditOnlyTheThinkingThatStillFitsGoesBack() {
        List<Message> talk = start("Be brief.");
        step(talk, 1);
        step(talk, 2);
        talk.set(3, Message.toolResult(new ToolCall("toolu_1", "read", JSON.readTree("{}"), "{}"), "(masked)"));   // compaction hides the first result
        assertThat(thinkingSent(talk)).containsExactly("sig-1");
        assertThat(body(talk).at("/messages/3/content/1/id").asText()).as("the turn itself stays").isEqualTo("toolu_2");

        step(talk, 3);   // written after the edit, so it fits what is sent now
        assertThat(thinkingSent(talk)).containsExactly("sig-1", "sig-3");

        talk.set(0, Message.system("Be brief. Two refunds are open."));   // everything rested on the instructions
        assertThat(thinkingSent(talk)).isEmpty();
        assertThat(body(talk).at("/thinking/type").asText()).isEqualTo("adaptive");
    }

    @Test
    void thinkingThatIsLeftOutTakesNoRoomInTheEstimate() {
        List<Message> talk = start("Be brief.");
        step(talk, 1);
        int with = com.agenticsystemdesign.evals.tokens.TokenEstimator.estimate(SignedThinking.of(request(talk)).messages(), 4);
        talk.set(0, Message.system("Be short."));   // as long as before
        assertThat(com.agenticsystemdesign.evals.tokens.TokenEstimator.estimate(SignedThinking.of(request(talk)).messages(), 4)).isEqualTo(with - 10);
    }

    private static List<Message> start(String system) {
        return new ArrayList<>(List.of(Message.system(system), Message.user("Check the stock.")));
    }

    /** Claude thinks, asks for a tool and gets its result; the turn is kept as the adapter keeps it. */
    private static void step(List<Message> talk, int n) {
        String blocks = """
                [{"type":"thinking","thinking":"","signature":"sig-%d"},{"type":"tool_use","id":"toolu_%d","name":"read","input":{}}]"""
                .formatted(n, n);
        var replay = new Message.Replay("anthropic", blocks, SignedThinking.of(request(talk)).prefix(), 10);
        var call = new ToolCall("toolu_%d".formatted(n), "read", JSON.readTree("{}"), "{}");
        talk.add(Message.assistant("Reading.", List.of(call))
                .withReplay(Message.Replay.parse(replay.text())));     // through storage and back
        talk.add(Message.toolResult(call, "result " + n));
    }

    private static List<String> thinkingSent(List<Message> talk) {
        return body(talk).findValues("signature").stream().map(JsonNode::asText).toList();
    }

    private static JsonNode body(List<Message> talk) {
        ModelRequest request = request(talk);
        return ObjectMappers.jsonMapper().valueToTree(new AnthropicModel(null, JSON, "claude-haiku-5-5", 32768).params(request).build()._body());
    }

    private static ModelRequest request(List<Message> messages) {
        return new ModelRequest("run-1", "agent", messages, TOOLS, 1024, true, null, null);
    }
}
