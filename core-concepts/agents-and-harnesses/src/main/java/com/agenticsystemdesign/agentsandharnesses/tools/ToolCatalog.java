package com.agenticsystemdesign.agentsandharnesses.tools;

import com.agenticsystemdesign.agentsandharnesses.contracts.ToolDefinition;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolDefinitions;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolName;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolScope;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Guarantee: the model is shown exactly the tools in its scope, in {@link ToolName} order, as the same bytes on every
 * call and every worker (constants, so they can start the stable prompt prefix). Each schema is also what the
 * arguments are checked against ({@link Arguments}), so what the model is told is what is enforced.
 *
 * <p>No definition names a destination or offers to publish: where a fix goes is policy, applied by the harness
 * after {@code finish_task}.
 */
@Component
public class ToolCatalog implements ToolDefinitions {

    private static final Map<ToolName, ToolDefinition> ALL = new EnumMap<>(ToolName.class);

    static {
        define(ToolName.LIST_FILES,
                "List the files in the workspace, or under one folder of it (path, e.g. src/shop). Paths are relative "
                        + "to the workspace root.",
                """
                {"type":"object","properties":{"path":{"type":"string"}},"additionalProperties":false}""");
        define(ToolName.READ_FILE,
                "Read a file in the workspace, with line numbers. path is relative to the workspace root, e.g. "
                        + "src/shop/Checkout.java.",
                """
                {"type":"object","properties":{"path":{"type":"string"}},"required":["path"],\
                "additionalProperties":false}""");
        define(ToolName.SEARCH_CODE,
                "Search every file in the workspace for a piece of text (case-insensitive). Returns matching lines as "
                        + "path:line: text.",
                """
                {"type":"object","properties":{"query":{"type":"string"}},"required":["query"],\
                "additionalProperties":false}""");
        define(ToolName.RUN_TESTS,
                "Compile the workspace and run its tests in a sandbox with no network. name_prefix runs only the tests "
                        + "whose name starts with it, e.g. checkout.discount; leave it out to run every test.",
                """
                {"type":"object","properties":{"name_prefix":{"type":"string"}},"additionalProperties":false}""");
        define(ToolName.EDIT_FILE,
                "Change one file in the workspace. action replace (the default): old_text, copied exactly from "
                        + "read_file without the line numbers, must appear once in the file and becomes new_text. "
                        + "action write: the whole file becomes new_text (creates it if needed). action delete: "
                        + "removes the file.",
                """
                {"type":"object","properties":{"path":{"type":"string"},\
                "action":{"type":"string","enum":["replace","write","delete"]},\
                "old_text":{"type":"string"},"new_text":{"type":"string"}},"required":["path"],\
                "additionalProperties":false}""");
        define(ToolName.READ_ARTIFACT,
                "Read lines of a long tool result that was stored as an artifact, by the reference its excerpt gave. "
                        + "from_line and to_line count from 1 and are inclusive; at most 60 lines at a time.",
                """
                {"type":"object","properties":{"ref":{"type":"string"},"from_line":{"type":"integer"},\
                "to_line":{"type":"integer"}},"required":["ref"],"additionalProperties":false}""");
        define(ToolName.READ_PROD_LOGS,
                "Search production logs for a piece of text. The logs contain customer data.",
                """
                {"type":"object","properties":{"query":{"type":"string"}},"required":["query"],\
                "additionalProperties":false}""");
        define(ToolName.INVESTIGATE,
                "Ask a helper agent one focused question. It reads the code with its own read-only tools and returns "
                        + "only its findings, e.g. 'Which callers of Money.format depend on how it rounds?'",
                """
                {"type":"object","properties":{"question":{"type":"string"}},"required":["question"],\
                "additionalProperties":false}""");
        define(ToolName.FINISH_TASK,
                "End the task. summary: what was wrong and what you changed, or what you found and why you stopped. "
                        + "The harness then checks the workspace itself and asks a maintainer to review any change.",
                """
                {"type":"object","properties":{"summary":{"type":"string"}},"required":["summary"],\
                "additionalProperties":false}""");
    }

    private static void define(ToolName tool, String description, String schema) {
        ALL.put(tool, new ToolDefinition(tool.wireName(), description, schema));
    }

    @Override
    public List<ToolDefinition> offered(ToolScope scope) {
        return ALL.entrySet().stream().filter(e -> scope.allows(e.getKey())).map(Map.Entry::getValue).toList();
    }

    /** The definition of one tool, in scope or not. */
    static ToolDefinition definition(ToolName tool) {
        return ALL.get(tool);
    }
}
