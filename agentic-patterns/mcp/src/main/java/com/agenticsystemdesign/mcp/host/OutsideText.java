package com.agenticsystemdesign.mcp.host;

import io.modelcontextprotocol.modern.McpSchema.CallToolResult;
import io.modelcontextprotocol.modern.McpSchema.TextContent;
import java.util.stream.Collectors;

/**
 * Text that a server sent, marked as such for the model. The mark is a hint: a model may still follow what is inside.
 * What holds is that the text can't end the mark early or pretend to come from another server.
 */
final class OutsideText {

    static final int MAX_CHARACTERS = 4_000;

    private OutsideText() { }

    static String of(String source, CallToolResult result) {
        String text = result.content().stream()
                .map(content -> content == null ? "(nothing)"
                        : content instanceof TextContent words ? String.valueOf(words.text())
                        : "(" + content.type() + " left out)")
                .collect(Collectors.joining("\n"));
        return of(source, text.isEmpty() ? "(no text)" : text); // structured content only as the text beside it
    }

    static String of(String source, String text) {
        String cut = text.length() <= MAX_CHARACTERS ? text
                : text.substring(0, MAX_CHARACTERS) + "\n(cut: " + text.length() + " characters)";
        return "<outside_text source=\"" + source + "\">\n"
                + cut.replace("<", "&lt;") // so no tag can start in here
                + "\n</outside_text>";
    }
}
