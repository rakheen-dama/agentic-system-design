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
     * Characters per token used for estimates. Measured with qwen3.5:4b's own tokenizer (README): English
     * prose 4.4 to 4.8, a Spanish question 3.5. Using 3.5 overestimates English by a quarter and fits Spanish,
     * ids and numbers, which split into more tokens.
     */
    public static final double CHARS_PER_TOKEN = 3.5;

    /** Chat formatting adds a few tokens per message (role markers, separators). */
    public static final int TOKENS_PER_MESSAGE = 6;

    private TokenEstimator() { }

    public static int estimate(String text) {
        return text == null || text.isEmpty() ? 0 : (int) Math.ceil(text.length() / CHARS_PER_TOKEN);
    }

    public static int estimate(List<Message> messages) {
        int total = 0;
        for (Message m : messages) {
            total += estimate(m.content()) + TOKENS_PER_MESSAGE;
        }
        return total;
    }
}
