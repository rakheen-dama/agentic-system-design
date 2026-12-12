package com.agenticsystemdesign.llmfundamentals.tokens;

import com.agenticsystemdesign.llmfundamentals.gateway.Message;
import java.util.List;

/**
 * A quick token estimate from character counts, for decisions made before a call (does it fit? what could
 * it cost?). It errs high on purpose: undercounting is the mistake that overflows a window or a budget.
 * The exact count comes from the model ({@code ModelGateway.countTokens}) or from the call's usage.
 */
public final class TokenEstimator {

    /**
     * The default ratio, for qwen3.5:4b. Measured with its own tokenizer (README): English prose 4.4 to 4.8,
     * a Spanish question 3.5. Tokenizers differ a lot: Claude's measures 2.2 to 3.4 on the same kind of text,
     * so each adapter reports its own ratio ({@code ModelAdapter.charsPerToken()}).
     */
    public static final double DEFAULT_CHARS_PER_TOKEN = 3.5;

    /** Chat formatting adds a few tokens per message (role markers, separators). */
    public static final int TOKENS_PER_MESSAGE = 6;

    private TokenEstimator() { }

    public static int estimate(String text, double charsPerToken) {
        return text == null || text.isEmpty() ? 0 : (int) Math.ceil(text.length() / charsPerToken);
    }

    public static int estimate(List<Message> messages, double charsPerToken) {
        int total = 0;
        for (Message m : messages) {
            total += estimate(m.content(), charsPerToken) + TOKENS_PER_MESSAGE;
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
