package com.agenticsystemdesign.llmfundamentals.tokens;

import com.agenticsystemdesign.llmfundamentals.gateway.ModelGateway;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelRequest;

/**
 * Input and output share one context window: the prompt plus the room reserved for the reply must fit.
 * Checked before the call, on an estimate that errs high.
 *
 * <p>Why the application has to do this itself: providers differ in what happens when a prompt doesn't fit.
 * Some reject it, some cut it down without saying so. Ollama 0.40's MLX runner (which runs qwen3.5:4b here)
 * ignores {@code num_ctx} and processes the whole prompt, so nothing below the application stops a
 * conversation from growing until it is slow, costly, and past what the model handles well.
 */
public final class ContextBudget {

    private ContextBudget() { }

    /** Estimated with the gateway's model: tokenizers differ, so the same prompt can fit one and not another. */
    public static Fit check(ModelRequest request, ModelGateway gateway) {
        return new Fit(gateway.estimateTokens(request.messages()), request.maxOutputTokens(), gateway.contextWindow());
    }

    public static Fit check(ModelRequest request, int window, double charsPerToken) {
        return new Fit(TokenEstimator.estimate(request.messages(), charsPerToken), request.maxOutputTokens(), window);
    }

    /** @throws ContextOverflowException when the prompt plus the reply's room exceed the window */
    public static Fit require(ModelRequest request, ModelGateway gateway) {
        Fit fit = check(request, gateway);
        if (!fit.fits()) {
            throw new ContextOverflowException(fit);
        }
        return fit;
    }

    public record Fit(int estimatedInputTokens, int reservedOutputTokens, int window) {

        public boolean fits() {
            return estimatedInputTokens + reservedOutputTokens <= window;
        }

        public int headroom() {
            return window - estimatedInputTokens - reservedOutputTokens;
        }
    }

    public static class ContextOverflowException extends RuntimeException {

        private final Fit fit;

        public ContextOverflowException(Fit fit) {
            super("Prompt (~%d tokens) plus reply room (%d) exceeds the %d-token context window by ~%d tokens"
                    .formatted(fit.estimatedInputTokens(), fit.reservedOutputTokens(), fit.window(),
                            -fit.headroom()));
            this.fit = fit;
        }

        public Fit fit() {
            return fit;
        }
    }
}
