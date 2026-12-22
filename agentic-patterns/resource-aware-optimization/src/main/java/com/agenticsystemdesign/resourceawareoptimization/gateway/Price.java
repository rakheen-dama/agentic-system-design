package com.agenticsystemdesign.resourceawareoptimization.gateway;

import com.agenticsystemdesign.resourceawareoptimization.gateway.ModelResponse.Usage;

/** What a model's tokens cost, in US dollars per million. Reasoning is billed as output. */
public record Price(double input, double output, double cacheRead) {

    private static final double PER_MILLION = 1_000_000.0;

    public Price {
        // With a price of zero (a setting left out) or NaN, no call would ever reach the budget.
        if (!(input > 0 && output > 0 && cacheRead > 0 && Double.isFinite(input + output + cacheRead))) {
            throw new IllegalArgumentException("every price must be a finite number above 0");
        }
    }

    public double cost(Usage usage) {
        int uncached = usage.inputTokens() - usage.cachedInputTokens();
        return (uncached * input + usage.cachedInputTokens() * cacheRead + usage.outputTokens() * output) / PER_MILLION;
    }

    /** The most a call with this much input can cost: every token at the dearer rate, and the whole reply limit used. */
    public double worstCase(int inputTokens, int maxOutputTokens) {
        return (inputTokens * Math.max(input, cacheRead) + maxOutputTokens * output) / PER_MILLION;
    }
}
