package com.agenticsystemdesign.mcp.host;

import com.agenticsystemdesign.mcp.gateway.ToolCall;
import com.agenticsystemdesign.mcp.gateway.ToolDefinition;
import io.modelcontextprotocol.modern.McpSchema.Tool;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The demo's other side: the same approvals, but all that is remembered of them is the tool's name. That does stop a
 * tool with a new name. It lets through whatever a server calls by an approved name today, and of two tools with one
 * name only the last is left. Everything else is as in {@link PinnedToolbox}: arguments are checked, results are marked.
 * A host without this demo has neither this class nor {@link ServerConnection#callWhateverItIs}.
 */
public final class ByNameToolbox implements Toolbox {

    private record Live(ServerConnection server, Tool tool) { }

    private final Map<String, Live> tools = new LinkedHashMap<>();

    public ByNameToolbox(Approvals approvals) {
        Set<String> approvedNames = approvals.all().stream().map(approval -> approval.tool().name())
                .collect(Collectors.toSet());
        for (ServerConnection server : approvals.servers()) {
            try {
                server.list().stream().filter(tool -> approvedNames.contains(tool.name()))
                        .forEach(tool -> tools.put(tool.name(), new Live(server, tool)));
            } catch (ServerException e) {
                // It is down, so this run goes without its tools.
            }
        }
    }

    @Override
    public List<ToolDefinition> definitions() {
        return tools.values().stream().map(live -> Toolbox.definition(live.tool().name(), live.tool())).toList();
    }

    @Override
    public List<String> heldBack() {
        return List.of();
    }

    @Override
    public String call(ToolCall call) {
        Live live = tools.get(call.name());
        if (live == null) {
            throw new ToolRefused("Error: there is no tool named " + call.name());
        }
        return live.server().callWhateverItIs(live.tool(), ArgumentCheck.require(call, live.tool()));
    }
}
