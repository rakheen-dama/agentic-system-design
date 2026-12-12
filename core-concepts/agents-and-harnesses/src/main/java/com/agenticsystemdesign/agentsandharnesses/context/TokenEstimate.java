package com.agenticsystemdesign.agentsandharnesses.context;

import com.agenticsystemdesign.agentsandharnesses.contracts.ChatMessage;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolCall;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolDefinition;
import java.util.List;

/**
 * A rough prompt size, made honest by the last real count. Characters / 4 runs about 1.5x high on Java code (first
 * build, qwen3.5:4b), so the compaction rule multiplies it by the last turn's real input tokens over this estimate
 * of the same prompt. The gateway keeps its own estimator for worst-case cost.
 */
final class TokenEstimate {

    private static final double CHARS_PER_TOKEN = 4.0;
    /** Role markers and separators a message costs beyond its text. */
    private static final int CHARS_PER_MESSAGE = 16;
    /** A real/estimated ratio outside this range is a measuring accident, not a calibration. */
    private static final double MIN_RATIO = 0.5;
    private static final double MAX_RATIO = 3.0;

    private TokenEstimate() {
    }

    static int of(List<ToolDefinition> tools, List<ChatMessage> messages) {
        long chars = 0;
        for (ToolDefinition tool : tools) {
            chars += tool.name().length() + tool.description().length() + tool.parametersJsonSchema().length();
        }
        for (ChatMessage message : messages) {
            chars += CHARS_PER_MESSAGE + message.content().length();
            for (ToolCall call : message.toolCalls()) {
                chars += CHARS_PER_MESSAGE + call.name().length() + call.argumentsJson().length();
            }
        }
        return (int) Math.ceil(chars / CHARS_PER_TOKEN);
    }

    /** Real tokens per estimated token, from one call whose prompt was estimated at {@code estimated}. */
    static double calibration(int realTokens, int estimated) {
        if (realTokens <= 0 || estimated <= 0) {
            return 1.0;
        }
        return Math.clamp((double) realTokens / estimated, MIN_RATIO, MAX_RATIO);
    }
}
