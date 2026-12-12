package com.agenticsystemdesign.agentsandharnesses.gateway;

import com.agenticsystemdesign.agentsandharnesses.contracts.ChatMessage;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolCall;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolDefinition;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Estimates a request's input tokens before it is sent, so the gateway can reserve the call's worst case.
 *
 * <p>Guarantee: the estimate tracks the provider's real count and errs high. The raw count (llm-fundamentals' rule:
 * runs of letters at 4 per token, every digit and symbol one token, non-ASCII by its UTF-8 bytes) ran ~1.5x high on
 * code in the first build. So real counts calibrate the estimate: it uses the highest real/raw ratio of the last
 * {@value #WINDOW} calls (a prose turn's low ratio must not shrink the reservation for a dense code turn), plus a 10%
 * margin for a prompt that tokenizes denser still.
 */
public class TokenEstimator {

    static final double LETTERS_PER_TOKEN = 4.0;
    /** Role markers and separators around each message or tool definition. */
    static final int TOKENS_PER_MESSAGE = 6;
    static final double MARGIN = 1.1;
    /** A single odd reading (an empty reply, a counting quirk) must not collapse the next reservation. */
    static final double MIN_RATIO = 0.5;

    static final int WINDOW = 8;

    private final Deque<Double> ratios = new ArrayDeque<>();

    /** The calibrated estimate for a raw count. */
    public int estimate(int raw) {
        return (int) Math.ceil(raw * ratio() * MARGIN);
    }

    /** Learns from a real count. */
    public synchronized void calibrate(int raw, int actualInputTokens) {
        if (raw > 0 && actualInputTokens > 0) {
            ratios.addLast(Math.max(MIN_RATIO, (double) actualInputTokens / raw));
            if (ratios.size() > WINDOW) {
                ratios.removeFirst();
            }
        }
    }

    /** 1.0 (the raw rule, which errs high) until a real count is known. */
    synchronized double ratio() {
        return ratios.stream().mapToDouble(Double::doubleValue).max().orElse(1.0);
    }

    /** The uncalibrated count of everything the request sends: tool definitions, then each message. */
    public static int raw(ModelRequest request) {
        int total = 0;
        for (ToolDefinition tool : request.tools()) {
            total += TOKENS_PER_MESSAGE + raw(tool.name()) + raw(tool.description()) + raw(tool.parametersJsonSchema());
        }
        for (ChatMessage message : request.messages()) {
            total += TOKENS_PER_MESSAGE + raw(message.content());
            for (ToolCall call : message.toolCalls()) {
                total += TOKENS_PER_MESSAGE + raw(call.name()) + raw(call.argumentsJson());
            }
        }
        return total;
    }

    static int raw(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        int letters = 0;
        int singles = 0;
        int nonAsciiBytes = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            int width = Character.charCount(cp);
            int next = i + width < text.length() ? text.codePointAt(i + width) : -1;
            if (cp > 127) {
                nonAsciiBytes += new String(Character.toChars(cp)).getBytes(StandardCharsets.UTF_8).length;
            } else if (Character.isLetter(cp) || (cp == ' ' && next >= 0 && next <= 127 && Character.isLetter(next))) {
                letters++; // a space before a word usually merges into the word's token
            } else {
                singles++;
            }
            i += width;
        }
        return (int) Math.ceil(letters / LETTERS_PER_TOKEN) + singles + (int) Math.ceil(nonAsciiBytes / 1.5);
    }
}
