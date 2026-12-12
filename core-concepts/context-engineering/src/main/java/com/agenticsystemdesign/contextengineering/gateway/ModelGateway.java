package com.agenticsystemdesign.contextengineering.gateway;

import java.util.List;

/**
 * The only way this module talks to a model. Every call goes through the same steps: check the run's budget and
 * step cap, call the provider (retrying what can be retried), price the result, log it, record it in the ledger.
 */
public interface ModelGateway {

    ModelResponse complete(ModelRequest request);

    /** Provider compaction: same steps as {@link #complete}. */
    ModelResponse compact(ModelRequest request, String instructions);

    boolean supportsCompaction();

    /** A quick estimate of a request's input, tool definitions included, for decisions made before a call. */
    int estimateTokens(List<Message> messages, List<ToolDefinition> tools);

    int estimateTokens(String text);

    int contextWindow();

    String provider();

    String model();
}
