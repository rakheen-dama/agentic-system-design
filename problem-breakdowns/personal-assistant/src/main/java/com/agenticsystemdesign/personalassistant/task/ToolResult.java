package com.agenticsystemdesign.personalassistant.task;

import com.agenticsystemdesign.personalassistant.broker.ActionView;

/**
 * What a tool call came to: a result for the model ({@code ok} false when it failed and counts toward the repair
 * limit), or an action the broker now holds, whose result the model gets once it settles.
 */
public record ToolResult(String text, boolean ok, ActionView action) {

    public static ToolResult ok(String text) {
        return new ToolResult(text, true, null);
    }

    public static ToolResult error(String text) {
        return new ToolResult(text, false, null);
    }

    public static ToolResult proposed(ActionView action) {
        return new ToolResult(null, true, action);
    }
}
