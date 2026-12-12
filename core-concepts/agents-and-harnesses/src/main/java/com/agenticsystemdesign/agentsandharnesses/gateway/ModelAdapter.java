package com.agenticsystemdesign.agentsandharnesses.gateway;

/**
 * One provider behind the gateway: scripted, Ollama or Anthropic. An adapter only translates; retries, budget,
 * pricing and logging live in {@link ModelGateway}, once, for every provider.
 */
public interface ModelAdapter {

    String provider();

    String model();

    /** How many tokens of input plus output this module budgets for. */
    int contextWindow();

    /** @throws ModelException when the provider fails; {@link ModelException#retryable()} says if trying again helps */
    ModelResponse complete(ModelRequest request);

    /** Letters per token for this model's tokenizer, erring low so estimates err high. */
    default double charsPerToken() {
        return TokenEstimator.DEFAULT_CHARS_PER_TOKEN;
    }
}
