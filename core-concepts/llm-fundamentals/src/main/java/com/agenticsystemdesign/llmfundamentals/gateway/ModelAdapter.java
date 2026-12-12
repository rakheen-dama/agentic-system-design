package com.agenticsystemdesign.llmfundamentals.gateway;

import com.agenticsystemdesign.llmfundamentals.tokens.TokenEstimator;

/**
 * One provider behind the gateway: scripted, Ollama or Anthropic. An adapter only translates; retries,
 * budgets, pricing and logging live in {@link DefaultModelGateway}, once, for every provider.
 */
public interface ModelAdapter {

    String provider();

    String model();

    /** How many tokens of input plus output this model is run with. */
    int contextWindow();

    /**
     * One call to the model. Adapters stream internally so they can time the first token, and pass each
     * piece of text to the listener as it arrives.
     *
     * @throws ModelException when the provider fails; {@link ModelException#retryable()} says if trying again
     *                        could help
     */
    ModelResponse complete(ModelRequest request, StreamListener listener);

    /** The model's own token count for this text, where the provider offers one. */
    int countTokens(String text);

    /**
     * Letters per token for runs of words in this model's tokenizer, erring low so estimates err high (digits,
     * punctuation and non-ASCII text are counted separately, see {@link TokenEstimator}). Used for decisions
     * made before a call (does it fit, what could it cost); measure again when you change the model.
     */
    default double charsPerToken() {
        return TokenEstimator.DEFAULT_CHARS_PER_TOKEN;
    }

    /** Receives text as the model generates it. */
    @FunctionalInterface
    interface StreamListener {

        StreamListener NONE = (kind, text) -> { };

        void onDelta(DeltaKind kind, String text);
    }

    enum DeltaKind { REASONING, CONTENT }
}
