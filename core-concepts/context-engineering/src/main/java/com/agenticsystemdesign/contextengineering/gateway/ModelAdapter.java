package com.agenticsystemdesign.contextengineering.gateway;

import com.agenticsystemdesign.contextengineering.tokens.TokenEstimator;

/**
 * One provider behind the gateway: scripted, Ollama or Anthropic. An adapter only translates; retries, budgets,
 * pricing, logging and the ledger live in {@link DefaultModelGateway}, once, for every provider.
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

    /** Whether the provider can summarise a conversation itself (Claude's on-demand compaction). */
    default boolean supportsCompaction() {
        return false;
    }

    /**
     * Asks the provider to replace the conversation with a summary it writes. The response carries a
     * {@link CompactionBlock} and no reply.
     *
     * @param instructions what the summary must keep, or null for the provider's own prompt
     */
    default ModelResponse compact(ModelRequest request, String instructions) {
        throw new UnsupportedOperationException(provider() + " has no compaction of its own; use HANDOFF");
    }
}
