package com.agenticsystemdesign.mcp.host;

import com.agenticsystemdesign.mcp.gateway.ToolCall;
import io.modelcontextprotocol.json.schema.JsonSchemaValidator.ValidationResponse;
import io.modelcontextprotocol.json.schema.jackson3.DefaultJsonSchemaValidator;
import io.modelcontextprotocol.modern.McpSchema.Tool;
import java.util.LinkedHashMap;
import java.util.Map;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Checks what the model wrote before it is sent. The server checks arguments too, but by then it has them, and it uses
 * its own schema of today.
 */
final class ArgumentCheck {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private ArgumentCheck() { }

    /** @return the arguments to send: every one is named in the tool's schema, and together they fit it */
    static Map<String, Object> require(ToolCall call, Tool tool) {
        if (call.arguments() == null) {
            throw refused(call, "the arguments are not a JSON object: " + call.rawArguments());
        }
        Map<String, Object> arguments = JSON.convertValue(call.arguments(),
                new TypeReference<LinkedHashMap<String, Object>>() { });
        Map<?, ?> named = tool.inputSchema().get("properties") instanceof Map<?, ?> properties ? properties : Map.of();
        for (String argument : arguments.keySet()) {
            if (!named.containsKey(argument)) { // refused even where the schema allows extra ones: nobody read about it
                throw refused(call, "it has no argument named " + argument);
            }
        }
        // A new validator each time: the SDK's shared one mixes up two schemas that give themselves the same $id.
        ValidationResponse fit;
        try {
            fit = new DefaultJsonSchemaValidator().validate(tool.inputSchema(), arguments);
        } catch (StackOverflowError e) { // a schema that refers to itself: approved, but nothing can be checked against it
            throw refused(call, "its schema can't be checked");
        }
        if (!fit.valid()) {
            throw refused(call, fit.errorMessage());
        }
        return arguments;
    }

    private static ToolRefused refused(ToolCall call, String reason) {
        return new ToolRefused("Error: " + call.name() + " was not called: " + reason);
    }
}
