package com.agenticsystemdesign.agentsandharnesses.contracts;

/**
 * What one model call used, as the provider reported it, plus the harness's own estimate.
 *
 * @param inputTokens          prompt tokens the provider counted (cached ones included)
 * @param outputTokens         reply tokens
 * @param cachedInputTokens    prompt tokens served from the provider's prefix cache
 * @param estimatedInputTokens the harness's estimate before the call (calibrated against inputTokens over time)
 * @param latencyMs            wall time of the call
 */
public record Usage(int inputTokens, int outputTokens, int cachedInputTokens, int estimatedInputTokens,
                    long latencyMs) {

    public static final Usage NONE = new Usage(0, 0, 0, 0, 0);
}
