package com.agenticsystemdesign.evals.tokens;

import com.agenticsystemdesign.evals.gateway.Message;
import com.agenticsystemdesign.evals.gateway.ToolCall;
import com.agenticsystemdesign.evals.gateway.ToolDefinition;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * A quick token estimate for decisions made before a call (does it fit? what could it cost? which section is
 * biggest?). It errs high on purpose: undercounting is the mistake that overflows a window or a budget. The real
 * count comes back in each call's usage.
 *
 * <p>Built and measured in llm-fundamentals (its README has the numbers): runs of letters at the model's
 * letters-per-token ratio, every digit and punctuation mark as one token, non-ASCII text by its UTF-8 bytes.
 * Here it also counts what tools add: the JSON of each definition, and the arguments of each call.
 */
public final class TokenEstimator {

    /** Letters per token for qwen3.5:4b. Each adapter reports its own. */
    public static final double DEFAULT_CHARS_PER_TOKEN = 4.0;

    /** Role markers and separators around each message. */
    public static final int TOKENS_PER_MESSAGE = 6;

    private static final double UTF8_BYTES_PER_TOKEN = 1.5;

    private TokenEstimator() { }

    public static int estimate(String text, double lettersPerToken) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        int wordChars = 0;
        int singles = 0;
        int nonAsciiBytes = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            int width = Character.charCount(cp);
            int next = i + width < text.length() ? text.codePointAt(i + width) : -1;
            if (cp > 127) {
                nonAsciiBytes += new String(Character.toChars(cp)).getBytes(StandardCharsets.UTF_8).length;
            } else if (Character.isLetter(cp) || (cp == ' ' && next >= 0 && next <= 127 && Character.isLetter(next))) {
                wordChars++;
            } else {
                singles++;
            }
            i += width;
        }
        int estimate = (int) Math.ceil(wordChars / lettersPerToken) + singles
                + (int) Math.ceil(nonAsciiBytes / UTF8_BYTES_PER_TOKEN);
        // Tokenizers split on spaces before anything else, so every word is at least one token: a run of one-letter
        // words would otherwise estimate at a quarter of its size and slip past the window check (found in review).
        // Ordinary prose averages more than one token per word, so this floor changes nothing there.
        return Math.max(estimate, words(text));
    }

    private static int words(String text) {
        int n = 0;
        boolean inWord = false;
        for (int i = 0; i < text.length(); i++) {
            boolean space = Character.isWhitespace(text.charAt(i));
            if (!space && !inWord) {
                n++;
            }
            inWord = !space;
        }
        return n;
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
        int total = 0;
        for (Message m : messages) {
            total += estimate(m, lettersPerToken);
        }
        return total;
    }

    /** A tool definition is rendered into the prompt as its JSON: name, description and schema. */
    public static int estimate(ToolDefinition tool, double lettersPerToken) {
        return TOKENS_PER_MESSAGE + estimate(tool.name(), lettersPerToken)
                + estimate(tool.description(), lettersPerToken) + estimate(tool.parameters().toString(), lettersPerToken);
    }

    public static int estimateTools(List<ToolDefinition> tools, double lettersPerToken) {
        int total = 0;
        for (ToolDefinition t : tools) {
            total += estimate(t, lettersPerToken);
        }
        return total;
    }

    public static int estimate(String text) {
        return estimate(text, DEFAULT_CHARS_PER_TOKEN);
    }

    public static int estimate(List<Message> messages) {
        return estimate(messages, DEFAULT_CHARS_PER_TOKEN);
    }
}
