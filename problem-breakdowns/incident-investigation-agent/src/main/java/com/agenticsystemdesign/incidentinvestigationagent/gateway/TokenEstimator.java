package com.agenticsystemdesign.incidentinvestigationagent.gateway;

import java.nio.charset.StandardCharsets;

/**
 * A quick token estimate for decisions made before a call (does it fit? what could it cost?). It errs high on
 * purpose: undercounting overflows a window or a budget. Built and measured in llm-fundamentals.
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
        int total = TOKENS_PER_MESSAGE + estimate(m.content(), lettersPerToken)
                + (m.replay() == null ? 0 : m.replay().tokens());
        for (ToolCall call : m.toolCalls()) {
            total += TOKENS_PER_MESSAGE + estimate(call.name(), lettersPerToken)
                    + estimate(call.arguments(), lettersPerToken);
        }
        return total;
    }

    /** A request's input: its messages, and its tool definitions (rendered as JSON: name, description, schema). */
    public static int estimate(ModelRequest request, double lettersPerToken) {
        int total = 0;
        for (Message m : SignedThinking.of(request).messages()) {     // thinking that no longer fits isn't sent
            total += estimate(m, lettersPerToken);
        }
        for (ToolDefinition t : request.tools()) {
            total += TOKENS_PER_MESSAGE + estimate(t.name(), lettersPerToken)
                    + estimate(t.description(), lettersPerToken)
                    + estimate(t.parameters().toString(), lettersPerToken);
        }
        return total;
    }

    public static int estimate(String text) {
        return estimate(text, DEFAULT_CHARS_PER_TOKEN);
    }
}
