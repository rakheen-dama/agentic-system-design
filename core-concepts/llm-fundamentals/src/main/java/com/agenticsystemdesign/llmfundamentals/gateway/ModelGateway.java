package com.agenticsystemdesign.llmfundamentals.gateway;

import com.agenticsystemdesign.llmfundamentals.gateway.ModelAdapter.StreamListener;

/**
 * The only way this module talks to a model. Every call goes through the same steps: check the run's
 * budget and step cap, call the provider (retrying what can be retried), price the result, log it.
 */
public interface ModelGateway {

    ModelResponse complete(ModelRequest request, StreamListener listener);

    default ModelResponse complete(ModelRequest request) {
        return complete(request, StreamListener.NONE);
    }

    int countTokens(String text);

    int contextWindow();

    String provider();

    String model();
}
