package com.agenticsystemdesign.mcp.host;

import io.modelcontextprotocol.modern.McpSchema.Tool;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * What a person reads before approving a tool: every field of it that the SDK knows, as the server sent it.
 *
 * @param name     what the model would call it
 * @param identity the server's URL or command line
 * @param approved the definition approved earlier, if this one is different, or null
 * @param changed  the fields that differ from it
 */
public record ToolCard(String name, String server, String identity, Status status, String fingerprint, Tool definition,
                       Tool approved, List<String> changed) {

    public enum Status {
        NEW,
        APPROVED,
        /** Approved once, and seen with another definition since. It can't be called until somebody approves again. */
        CHANGED
    }

    static ToolCard of(ServerConnection server, Tool tool, Status status, Tool approved) {
        List<String> changed = approved == null ? List.of() : changes(approved, tool);
        return new ToolCard(server.prefixed(tool), server.id(), server.identity(), status,
                server.fingerprint(tool), tool, changed.isEmpty() ? null : approved, changed);
    }

    private static List<String> changes(Tool before, Tool after) {
        return Stream.of(
                Map.entry("title", Objects.equals(before.title(), after.title())),
                Map.entry("description", Objects.equals(before.description(), after.description())),
                Map.entry("inputSchema", Objects.equals(before.inputSchema(), after.inputSchema())),
                Map.entry("outputSchema", Objects.equals(before.outputSchema(), after.outputSchema())),
                Map.entry("annotations", Objects.equals(before.annotations(), after.annotations())),
                Map.entry("icons", Objects.equals(before.icons(), after.icons())),
                Map.entry("_meta", Objects.equals(before.meta(), after.meta())))
                .filter(same -> !same.getValue()).map(Map.Entry::getKey).toList();
    }
}
