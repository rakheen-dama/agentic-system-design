package com.agenticsystemdesign.personalassistant.gateway;

/**
 * One provider behind the gateway: scripted, Ollama or Anthropic. An adapter only translates and streams; retries,
 * budgets, pricing, logging and the trace live in {@link ModelGateway}, once, for every provider.
 */
public interface ModelAdapter {

    String provider();

    String model();

    /** How many tokens of input plus output this module budgets for (the app enforces it). */
    int contextWindow();

    /**
     * Sends the request and streams visible reply text to {@code sink} as it arrives.
     *
     * @throws ModelException when the provider fails; {@link ModelException#retryable()} says if trying again helps
     */
    ModelResponse complete(ModelRequest request, DeltaSink sink);

    /** Letters per token for this model's tokenizer, erring low so estimates err high (see TokenEstimator). */
    default double charsPerToken() {
        return TokenEstimator.DEFAULT_CHARS_PER_TOKEN;
    }
}
