package com.agenticsystemdesign.agentsandharnesses.contracts;

/**
 * What one model call used, as the provider reported it, plus the harness's own estimate.
 *
 * @param inputTokens          prompt tokens the provider counted: plain, cache reads and cache writes together
 * @param outputTokens         reply tokens
 * @param cachedInputTokens    prompt tokens read from the provider's prefix cache
 * @param cacheWriteTokens     prompt tokens written to the provider's prefix cache (priced apart on Anthropic;
 *                             Ollama reports none)
 * @param estimatedInputTokens the harness's estimate before the call (calibrated against inputTokens over time)
 * @param latencyMs            wall time of the call
 */
public record Usage(int inputTokens, int outputTokens, int cachedInputTokens, int cacheWriteTokens,
                    int estimatedInputTokens, long latencyMs) {

    public static final Usage NONE = new Usage(0, 0, 0, 0, 0, 0);
}
