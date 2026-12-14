package com.agenticsystemdesign.incidentinvestigationagent.gateway;

/**
 * One provider behind the gateway: scripted, Ollama or Anthropic, for one model. An adapter only translates;
 * reservations, retries, pricing and logging live in {@link ModelGateway}, once, for every provider.
 */
public interface ModelAdapter {

    String provider();

    String model();

    /**
     * Sends the request.
     *
     * @throws ModelException when the provider fails; {@link ModelException#retryable()} says if trying again helps
     */
    ModelResponse complete(ModelRequest request, CallOptions options);

    /** Letters per token for this model's tokenizer, erring low so estimates err high (see TokenEstimator). */
    default double charsPerToken() {
        return TokenEstimator.DEFAULT_CHARS_PER_TOKEN;
    }
}
