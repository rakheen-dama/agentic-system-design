package com.agenticsystemdesign.codereviewbot.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.codereviewbot.gateway.ModelResponse.FinishReason;
import com.anthropic.core.ObjectMappers;
import com.anthropic.models.beta.messages.BetaContentBlock;
import com.fasterxml.jackson.core.type.TypeReference;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Sonnet 5.6 always thinks: a tool loop has to send its signed thinking back unchanged (found in the first live run). */
class ClaudeTurnReplayTest {

    @Test
    void aStoredTurnGoesBackWithItsSignedThinkingInPlace() throws Exception {
        List<BetaContentBlock> answer = ObjectMappers.jsonMapper().readValue("""
                [{"type":"thinking","thinking":"","signature":"c2lnbmVk"},{"type":"text","text":"Let me read it."},
                 {"type":"tool_use","id":"toolu_1","name":"read_file","input":{"path":"A.java"}}]""",
                new TypeReference<>() { });
        var call = new ToolCall("toolu_1", "read_file", "{\"path\":\"A.java\"}");
        var reply = new ModelResponse("anthropic", "claude-sonnet-5-6", "Let me read it.", "", List.of(call),
                FinishReason.TOOL_CALLS, null, 1, 0,
                new Message.Replay("anthropic", AnthropicModel.storable(answer), 40));

        // through the database's JSON and back, as a turn travels between two steps
        var json = JsonMapper.builder().build();
        Message kept = json.readValue(json.writeValueAsString(Message.assistant(reply)), Message.class);
        var request = ModelRequest.of("verifier/1/step-2", List.of(Message.user("Check this."), kept,
                Message.toolResult("toolu_1", "read_file", "1| class A { }")), List.of(), 1024);
        var body = new AnthropicModel(null, json, "claude-sonnet-5-6")
                .params(request, new CallOptions(Role.VERIFIER, "verifier/1", true, "medium", 32768)).build()._body();
        var sent = ObjectMappers.jsonMapper().valueToTree(body);

        assertThat(sent.at("/thinking/type").asText()).isEqualTo("adaptive");
        assertThat(sent.at("/messages/1/content/0/type").asText()).isEqualTo("thinking");
        assertThat(sent.at("/messages/1/content/0/signature").asText()).isEqualTo("c2lnbmVk");
        assertThat(sent.at("/messages/1/content/2/id").asText()).isEqualTo("toolu_1");
    }
}
