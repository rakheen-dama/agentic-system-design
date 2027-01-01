package com.agenticsystemdesign.multiagentcoordination.gateway;

/**
 * A quick token count for decisions made before a call: does it fit, and what could it cost? It errs high on purpose,
 * because counting too few overflows a window or a budget. Built and measured in llm-fundamentals. Known gap: ids
 * and random letters, where it counted 71 tokens and the model read 83. {@link com.agenticsystemdesign.multiagentcoordination.run.Run}
 * says what that means for a budget.
 *
 * <p>The model reads more than we send: its chat template adds markers. The allowance for them was measured on qwen3.5:4b
 * (Ollama 0.40.22, 2026-12-20). A schema isn't counted: Ollama keeps it out of the prompt.
 */
public final class TokenEstimator {

    private static final double LETTERS_PER_TOKEN = 4.0;
    private static final double NON_ASCII_BYTES_PER_TOKEN = 1.5;
    private static final int TOKENS_PER_REQUEST = 10;
    private static final int TOKENS_PER_MESSAGE = 6;

    private TokenEstimator() { }

    public static int estimate(ModelRequest request) {
        return TOKENS_PER_REQUEST + request.messages().stream()
                .mapToInt(message -> TOKENS_PER_MESSAGE + estimate(message.content())).sum();
    }

    /** Letters share tokens; digits, punctuation and stray spaces get one each; every word is at least one token. */
    static int estimate(String text) {
        int letters = 0;
        int singles = 0;
        int nonAsciiBytes = 0;
        int words = 0;
        char previous = '\n';
        for (char c : text.toCharArray()) {
            if (!Character.isWhitespace(c) && Character.isWhitespace(previous)) {
                words++;
            }
            if (c > 127) {
                nonAsciiBytes += c < 0x800 || Character.isSurrogate(c) ? 2 : 3; // its length in UTF-8
            } else if (!Character.isLetter(c)) {
                singles++;
            } else if (previous == ' ') { // the space before a word is part of the word's first token
                singles--;
                letters += 2;
            } else {
                letters++;
            }
            previous = c;
        }
        int estimate = (int) Math.ceil(letters / LETTERS_PER_TOKEN) + singles
                + (int) Math.ceil(nonAsciiBytes / NON_ASCII_BYTES_PER_TOKEN);
        return Math.max(estimate, words);
    }
}
