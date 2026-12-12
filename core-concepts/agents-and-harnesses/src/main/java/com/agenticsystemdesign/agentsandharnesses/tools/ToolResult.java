package com.agenticsystemdesign.agentsandharnesses.tools;

/**
 * What a tool call produced. {@code content} goes back to the model as the tool result. {@code signal} tells the
 * loop what to do next: carry on, end the run (finish_task) or pause for a person (publish_fix).
 */
public record ToolResult(String content, Outcome outcome, Signal signal) {

    public enum Outcome { OK, ERROR, DENIED }

    public enum Signal { CONTINUE, FINISH, PAUSE }

    public static ToolResult ok(String content) {
        return new ToolResult(content, Outcome.OK, Signal.CONTINUE);
    }

    public static ToolResult error(String content) {
        return new ToolResult(content, Outcome.ERROR, Signal.CONTINUE);
    }

    public static ToolResult denied(String content) {
        return new ToolResult(content, Outcome.DENIED, Signal.CONTINUE);
    }

    public ToolResult withContent(String c) {
        return new ToolResult(c, outcome, signal);
    }

    public boolean failed() {
        return outcome != Outcome.OK;
    }
}
