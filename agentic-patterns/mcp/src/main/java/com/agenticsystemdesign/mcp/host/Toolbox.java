package com.agenticsystemdesign.mcp.host;

import com.agenticsystemdesign.mcp.gateway.ToolCall;
import com.agenticsystemdesign.mcp.gateway.ToolDefinition;
import io.modelcontextprotocol.modern.McpSchema.Tool;
import java.util.List;
import tools.jackson.databind.json.JsonMapper;

/** The tools of one run: what the model is told about them, and what happens when it calls one. */
public interface Toolbox {

    List<ToolDefinition> definitions();

    /** Tools of this run that nobody may call until a person has looked at them again. */
    List<String> heldBack();

    /**
     * @return the result, marked as outside text
     * @throws ToolRefused     when the call wasn't made
     * @throws ServerException when it gave no result
     */
    String call(ToolCall call);

    /** A server's definition as the model gets it: name, description and input schema. The rest isn't for the model. */
    static ToolDefinition definition(String name, Tool tool) {
        return new ToolDefinition(name, tool.description() == null ? "" : tool.description(),
                JsonMapper.shared().valueToTree(tool.inputSchema()));
    }
}
