package com.agenticsystemdesign.agentsandharnesses.gateway;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * A quick token estimate for decisions made before a call (does it fit? what could it cost? is it time to
 * compact?). It errs high on purpose. Built and measured in llm-fundamentals: runs of letters at the model's
 * letters-per-token ratio, every digit and punctuation mark as one token, non-ASCII text by its UTF-8 bytes.
 */
public final class TokenEstimator {

    /** Letters per token for qwen3.5:4b. Each adapter reports its own. */
    public static final double DEFAULT_CHARS_PER_TOKEN = 4.0;

    /** Role markers and separators around each message. */
    public static final int TOKENS_PER_MESSAGE = 6;

    private TokenEstimator() { }

    public static int estimate(String text, double lettersPerToken) {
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
                letters++;
            } else {
                singles++;
            }
            i += width;
        }
        return (int) Math.ceil(letters / lettersPerToken) + singles + (int) Math.ceil(nonAsciiBytes / 1.5);
    }

    public static int estimate(Message m, double lettersPerToken) {
        int total = TOKENS_PER_MESSAGE + estimate(m.content(), lettersPerToken);
        for (ToolCall call : m.toolCalls()) {
            total += TOKENS_PER_MESSAGE + estimate(call.name(), lettersPerToken)
                    + estimate(call.arguments() != null ? call.arguments().toString() : call.rawArguments(),
                    lettersPerToken);
        }
        return total;
    }

    public static int estimate(List<Message> messages, double lettersPerToken) {
        return messages.stream().mapToInt(m -> estimate(m, lettersPerToken)).sum();
    }

    /** A tool definition is rendered into the prompt as its JSON: name, description and schema. */
    public static int estimateTools(List<ToolDefinition> tools, double lettersPerToken) {
        return tools.stream().mapToInt(t -> TOKENS_PER_MESSAGE + estimate(t.name(), lettersPerToken)
                + estimate(t.description(), lettersPerToken) + estimate(t.parameters().toString(), lettersPerToken))
                .sum();
    }

    public static int estimate(String text) {
        return estimate(text, DEFAULT_CHARS_PER_TOKEN);
    }
}
