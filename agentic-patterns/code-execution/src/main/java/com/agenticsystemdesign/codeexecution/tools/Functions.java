package com.agenticsystemdesign.codeexecution.tools;

import java.util.List;
import java.util.stream.Collectors;

/** The tools as Python functions: what the model is shown of them, and what its program really calls. */
public final class Functions {

    private Functions() { }

    /** For the prompt: names, types and descriptions, no code. */
    public static String shown(List<Tool> tools) {
        return tools.stream().map(tool -> "def %s(%s) -> %s:\n    \"\"\"%s\"\"\"\n".formatted(tool.name(),
                parameters(tool, "%s: str"), tool.returns(), tool.description())).collect(Collectors.joining("\n"));
    }

    /** For the container. Each function asks us, and holds no text but names that {@link Tool} has checked. */
    public static String python(List<Tool> tools) {
        return tools.stream().map(tool -> "def %s(%s):\n    return call_tool(\"%s\", {%s})\n".formatted(tool.name(),
                parameters(tool, "%s"), tool.name(), parameters(tool, "\"%1$s\": %1$s")))
                .collect(Collectors.joining("\n"));
    }

    private static String parameters(Tool tool, String form) {
        return tool.parameters().stream().map(p -> form.formatted(p.name())).collect(Collectors.joining(", "));
    }
}
