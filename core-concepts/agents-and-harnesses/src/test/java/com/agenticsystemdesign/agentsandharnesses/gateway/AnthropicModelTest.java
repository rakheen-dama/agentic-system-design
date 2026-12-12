package com.agenticsystemdesign.agentsandharnesses.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** The request builder only: no client, no network. */
class AnthropicModelTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void a_closed_tool_schema_stays_closed_on_the_wire() {
        var tool = new ToolDefinition("read_file", "Read a file.", JSON.readTree("""
                {"type":"object","properties":{"path":{"type":"string"}},"required":["path"],
                 "additionalProperties":false}"""));
        var request = new ModelRequest(new RunScope("T-1", 1, "w", "main"), "turn",
                List.of(Message.system("s"), Message.user("u")), List.of(tool), 100, false);

        var params = new AnthropicModel(null, JSON, "claude-haiku-5-5", 8192).params(request);

        assertThat(params.tools().orElseThrow().getFirst().toString()).contains("additionalProperties=false");
    }
}
