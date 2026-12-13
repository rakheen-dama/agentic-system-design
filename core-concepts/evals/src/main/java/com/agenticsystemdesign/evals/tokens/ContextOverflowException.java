package com.agenticsystemdesign.evals.tokens;

/**
 * A request would not fit the window: its input plus the output room it reserves is more than the model is run
 * with. Thrown before sending. Ollama's MLX runner ignores {@code num_ctx} (measured in llm-fundamentals), so
 * without this check an oversized request would simply run, slower and with nothing to say it was too big.
 */
public class ContextOverflowException extends RuntimeException {

    public ContextOverflowException(String purpose, int inputTokens, int outputTokens, int window) {
        super("Call '%s' would not fit: about %d input tokens + %d reserved for the reply > %d-token window"
                .formatted(purpose, inputTokens, outputTokens, window));
    }
}
