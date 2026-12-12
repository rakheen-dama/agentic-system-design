package com.agenticsystemdesign.llmfundamentals.gateway;

import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * Everything one model call needs, in one provider-neutral shape.
 *
 * @param runId           which run pays for this call (budget and step cap are per run)
 * @param purpose         a short label for the call log, e.g. "refund-decision"
 * @param messages        the conversation sent to the model, system message first
 * @param maxOutputTokens the length limit; reasoning tokens count against it too
 * @param sampling        temperature and friends; {@link Sampling#MODEL_DEFAULTS} leaves them to the model
 * @param think           whether the model may reason before answering
 * @param responseSchema  a JSON schema the reply must match (constrained decoding), or null for free text
 * @param topLogprobs     how many alternative tokens to report per position, or null for none
 */
public record ModelRequest(
        String runId,
        String purpose,
        List<Message> messages,
        int maxOutputTokens,
        Sampling sampling,
        boolean think,
        JsonNode responseSchema,
        Integer topLogprobs) {

    public ModelRequest {
        messages = List.copyOf(messages);
        if (maxOutputTokens <= 0) {
            throw new IllegalArgumentException("maxOutputTokens must be positive");
        }
    }

    public static ModelRequest of(String runId, String purpose, List<Message> messages) {
        return new ModelRequest(runId, purpose, messages, 1024, Sampling.MODEL_DEFAULTS, false, null, null);
    }

    public ModelRequest withMaxOutputTokens(int max) {
        return new ModelRequest(runId, purpose, messages, max, sampling, think, responseSchema, topLogprobs);
    }

    public ModelRequest withSampling(Sampling s) {
        return new ModelRequest(runId, purpose, messages, maxOutputTokens, s, think, responseSchema, topLogprobs);
    }

    public ModelRequest withThink(boolean t) {
        return new ModelRequest(runId, purpose, messages, maxOutputTokens, sampling, t, responseSchema, topLogprobs);
    }

    public ModelRequest withSchema(JsonNode schema) {
        return new ModelRequest(runId, purpose, messages, maxOutputTokens, sampling, think, schema, topLogprobs);
    }

    public ModelRequest withTopLogprobs(Integer n) {
        return new ModelRequest(runId, purpose, messages, maxOutputTokens, sampling, think, responseSchema, n);
    }

    public ModelRequest withMessages(List<Message> m) {
        return new ModelRequest(runId, purpose, m, maxOutputTokens, sampling, think, responseSchema, topLogprobs);
    }

    /** A copy with more messages on the end: how a retry shows the model what went wrong. */
    public ModelRequest append(Message... more) {
        List<Message> all = new ArrayList<>(messages);
        all.addAll(List.of(more));
        return withMessages(all);
    }

    /** How the sampler picks each token. Null fields mean "use the model's default". */
    public record Sampling(Double temperature, Double topP, Integer topK, Integer seed) {

        public static final Sampling MODEL_DEFAULTS = new Sampling(null, null, null, null);

        /** Temperature 0: always the most likely token (greedy decoding), as far as the server is deterministic. */
        public static Sampling greedy() {
            return new Sampling(0.0, null, null, null);
        }

        public static Sampling temperature(double t) {
            return new Sampling(t, null, null, null);
        }
    }
}
