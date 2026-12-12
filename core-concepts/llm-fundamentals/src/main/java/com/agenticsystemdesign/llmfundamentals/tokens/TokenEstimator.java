package com.agenticsystemdesign.llmfundamentals.tokens;

import com.agenticsystemdesign.llmfundamentals.gateway.Message;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * A quick token estimate for decisions made before a call (does it fit? what could it cost?). It errs high on
 * purpose: undercounting is the mistake that overflows a window or a budget. The exact count comes from the
 * model ({@code ModelGateway.countTokens}) or from the call's usage.
 *
 * <p>One characters-per-token ratio isn't enough, because tokenizers treat kinds of text differently. Measured
 * with qwen3.5:4b's own tokenizer (README): English prose 4.8 characters per token, but every digit is its own
 * token, an emoji takes about two, and Chinese about one per 1.5 characters. So the estimate counts by kind:
 * <ul>
 *   <li>runs of ASCII letters, with the space in front of each word, at the model's letters-per-token ratio;</li>
 *   <li>every digit, punctuation mark and other space as one token;</li>
 *   <li>everything outside ASCII (accents, CJK, emoji) at one token per 1.5 UTF-8 bytes.</li>
 * </ul>
 * On every text measured for qwen3.5:4b and Claude Haiku 5.5 this is at or above the real count, and about 1.3x
 * over on English prose.
 */
public final class TokenEstimator {

    /** Letters per token for qwen3.5:4b. Each adapter reports its own ({@code ModelAdapter.charsPerToken()}). */
    public static final double DEFAULT_CHARS_PER_TOKEN = 4.0;

    /** Chat formatting adds a few tokens per message (role markers, separators). */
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
            int next = i + Character.charCount(cp) < text.length() ? text.codePointAt(i + Character.charCount(cp)) : -1;
            if (cp > 127) {
                nonAsciiBytes += new String(Character.toChars(cp)).getBytes(StandardCharsets.UTF_8).length;
            } else if (Character.isLetter(cp) || (cp == ' ' && next >= 0 && next <= 127 && Character.isLetter(next))) {
                wordChars++;
            } else {
                singles++; // digits, punctuation, spaces not followed by a word
            }
            i += Character.charCount(cp);
        }
        return (int) Math.ceil(wordChars / lettersPerToken) + singles
                + (int) Math.ceil(nonAsciiBytes / UTF8_BYTES_PER_TOKEN);
    }

    public static int estimate(List<Message> messages, double lettersPerToken) {
        int total = 0;
        for (Message m : messages) {
            total += estimate(m.content(), lettersPerToken) + TOKENS_PER_MESSAGE;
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
