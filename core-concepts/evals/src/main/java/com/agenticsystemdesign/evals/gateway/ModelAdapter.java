package com.agenticsystemdesign.evals.gateway;

import com.agenticsystemdesign.evals.tokens.TokenEstimator;

/**
 * One provider behind the gateway: scripted, Ollama or Anthropic. An adapter only translates; retries, budgets,
 * pricing and logging live in {@link DefaultModelGateway}, once, for every provider.
 */
public interface ModelAdapter {

    String provider();

    String model();

    /** How many tokens of input plus output this module budgets for (the app enforces it, see ContextWindow). */
    int contextWindow();

    /** @throws ModelException when the provider fails; {@link ModelException#retryable()} says if trying again helps */
    ModelResponse complete(ModelRequest request);

    /** Letters per token for this model's tokenizer, erring low so estimates err high (see TokenEstimator). */
    default double charsPerToken() {
        return TokenEstimator.DEFAULT_CHARS_PER_TOKEN;
    }

}
