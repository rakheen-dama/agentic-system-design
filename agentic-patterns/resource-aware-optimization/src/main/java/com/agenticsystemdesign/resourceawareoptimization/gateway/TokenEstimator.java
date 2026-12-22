package com.agenticsystemdesign.resourceawareoptimization.gateway;

/**
 * A quick token count for decisions made before a call: does it fit, and what could it cost? It errs high on purpose,
 * because counting too few overflows a window or a budget. Built and measured in llm-fundamentals. Known gap: ids
 * and random letters, where it counted 71 tokens and the model read 83. {@link com.agenticsystemdesign.resourceawareoptimization.run.Run}
 * says what that means for a budget.
 *
 * <p>The model reads more than we send: its chat template adds markers and, once there are tools, a page of rules for
 * calling them. The allowances for that were measured on qwen3.5:4b (Ollama 0.40.22, 2026-12-20).
 */
public final class TokenEstimator {

    private static final double LETTERS_PER_TOKEN = 4.0;
    private static final double NON_ASCII_BYTES_PER_TOKEN = 1.5;
    private static final int TOKENS_PER_REQUEST = 10;
    private static final int TOKENS_PER_MESSAGE = 6;
    private static final int TOKENS_PER_TOOL = 20; // a definition, or a call
    private static final int TOKENS_FOR_TOOL_RULES = 220;

    private TokenEstimator() { }

    public static int estimate(ModelRequest request) {
        int tokens = TOKENS_PER_REQUEST + (request.tools().isEmpty() ? 0 : TOKENS_FOR_TOOL_RULES);
        for (Message message : request.messages()) {
            tokens += TOKENS_PER_MESSAGE + estimate(message.content());
            for (ToolCall call : message.toolCalls()) {
                tokens += TOKENS_PER_TOOL + estimate(call.name()) + estimate(call.rawArguments());
            }
        }
        for (ToolDefinition tool : request.tools()) {
            tokens += TOKENS_PER_TOOL + estimate(tool.name()) + estimate(tool.description())
                    + estimate(tool.parameters().toString());
        }
        return tokens;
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
