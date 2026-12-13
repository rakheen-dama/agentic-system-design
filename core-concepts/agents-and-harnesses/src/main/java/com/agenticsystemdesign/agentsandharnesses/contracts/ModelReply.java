package com.agenticsystemdesign.agentsandharnesses.contracts;

import java.util.List;

/**
 * What an adapter got back: the parts of a {@link ModelTurn}. The gateway adds cost, the estimate and the attempt.
 *
 * @param text       the reply text, reasoning removed
 * @param toolCalls  calls in the model's order; arguments exactly as sent (possibly malformed JSON)
 * @param usage      tokens as the provider counted them ({@code estimatedInputTokens} 0: the gateway fills it)
 * @param stopReason the provider's reason (end_turn, tool_use, max_tokens...)
 */
public record ModelReply(String text, List<ToolCall> toolCalls, Usage usage, String stopReason) {

    public ModelReply {
        text = text == null ? "" : text;
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
    }
}
