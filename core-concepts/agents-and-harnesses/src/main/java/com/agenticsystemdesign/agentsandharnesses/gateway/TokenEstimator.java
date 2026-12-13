package com.agenticsystemdesign.agentsandharnesses.gateway;

import com.agenticsystemdesign.agentsandharnesses.contracts.ChatMessage;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolCall;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolDefinition;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * The harness's one token estimator: one counting rule, calibrated by real counts.
 *
 * <p>The raw count (llm-fundamentals' rule: runs of letters at 4 per token, every digit and symbol one token,
 * non-ASCII by its UTF-8 bytes) ran ~1.5x high on code in the first build, so both of its users scale it by
 * real/raw ratios:
 * <ul>
 *   <li><b>The gateway's worst case</b> ({@link #estimate}): must err high, since it reserves money. It uses the
 *       highest ratio of the last {@value #WINDOW} calls this process made (a prose turn's low ratio must not shrink
 *       the reservation for a dense code turn), plus a 10% margin.</li>
 *   <li><b>The context's compaction rule</b> ({@link #ratio}): must be the same on every worker, since the fold is
 *       derived state. It uses the run's own last call, read from the trace, never this process's window.</li>
 * </ul>
 */
@Component
public class TokenEstimator {

    static final double LETTERS_PER_TOKEN = 4.0;
    /** Role markers and separators around each message or tool definition. */
    static final int TOKENS_PER_MESSAGE = 6;
    static final double MARGIN = 1.1;
    /** A single odd reading (an empty reply, a counting quirk) must not collapse the next reservation. */
    static final double MIN_RATIO = 0.5;
    /** A ratio above this is a measuring accident, not a calibration. */
    static final double MAX_RATIO = 3.0;

    static final int WINDOW = 8;

    private final Deque<Double> ratios = new ArrayDeque<>();

    /** The calibrated estimate for a raw count. */
    public int estimate(int raw) {
        return (int) Math.ceil(raw * ratio() * MARGIN);
    }

    /** Learns from a real count. */
    public synchronized void calibrate(int raw, int actualInputTokens) {
        if (raw > 0 && actualInputTokens > 0) {
            ratios.addLast(ratio(actualInputTokens, raw));
            if (ratios.size() > WINDOW) {
                ratios.removeFirst();
            }
        }
    }

    /** 1.0 (the raw rule, which errs high) until a real count is known. */
    synchronized double ratio() {
        return ratios.stream().mapToDouble(Double::doubleValue).max().orElse(1.0);
    }

    /** Real tokens per raw token, from one call: what the compaction rule scales its count by. Pure. */
    public static double ratio(int realTokens, int rawTokens) {
        if (realTokens <= 0 || rawTokens <= 0) {
            return 1.0;
        }
        return Math.clamp((double) realTokens / rawTokens, MIN_RATIO, MAX_RATIO);
    }

    /** The uncalibrated count of everything the request sends. */
    public static int raw(ModelRequest request) {
        return raw(request.tools(), request.messages());
    }

    /** The uncalibrated count of tool definitions, then each message. */
    public static int raw(List<ToolDefinition> tools, List<ChatMessage> messages) {
        int total = 0;
        for (ToolDefinition tool : tools) {
            total += TOKENS_PER_MESSAGE + raw(tool.name()) + raw(tool.description()) + raw(tool.parametersJsonSchema());
        }
        for (ChatMessage message : messages) {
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
