package com.agenticsystemdesign.llmfundamentals.gateway;

import com.agenticsystemdesign.llmfundamentals.gateway.ModelAdapter.StreamListener;
import java.util.List;

/**
 * The only way this module talks to a model. Every call goes through the same steps: check the run's
 * budget and step cap, call the provider (retrying what can be retried), price the result, log it.
 */
public interface ModelGateway {

    ModelResponse complete(ModelRequest request, StreamListener listener);

    default ModelResponse complete(ModelRequest request) {
        return complete(request, StreamListener.NONE);
    }

    /** The model's own count, as a call on the run: it takes a step and is logged. */
    int countTokens(String runId, String text);

    /** A quick estimate with this model's characters-per-token ratio, for decisions made before a call. */
    int estimateTokens(List<Message> messages);

    int estimateTokens(String text);

    int contextWindow();

    String provider();

    String model();
}
