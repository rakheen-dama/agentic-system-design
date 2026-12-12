package com.agenticsystemdesign.agentsandharnesses.gateway;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties.Price;
import java.util.Map;

/**
 * Turns token counts into dollars: uncached input x input price + cache reads x cache-read price + cache writes x
 * cache-write price + output x output price.
 */
public class PriceTable {

    private static final double PER_MILLION = 1_000_000.0;

    private final Map<String, Price> prices;

    public PriceTable(Map<String, Price> prices) {
        this.prices = Map.copyOf(prices);
    }

    /** @throws IllegalStateException for a model with no price: a zero price would switch the budget cap off */
    public Price priceOf(String model) {
        Price p = prices.get(model);
        if (p == null) {
            throw new IllegalStateException("No price for model '" + model + "': add it under agent.pricing");
        }
        return p;
    }

    public double cost(String model, ModelResponse.Usage usage) {
        Price p = priceOf(model);
        int uncached = Math.max(0, usage.inputTokens() - usage.cachedInputTokens() - usage.cacheWriteTokens());
        return (uncached * p.input() + usage.cachedInputTokens() * p.cacheRead()
                + usage.cacheWriteTokens() * p.cacheWrite() + usage.outputTokens() * p.output()) / PER_MILLION;
    }

    /** The most a call could cost before it is sent: every input token at the dearer price, the full output limit. */
    public double worstCase(String model, int estimatedInputTokens, int maxOutputTokens) {
        Price p = priceOf(model);
        return (estimatedInputTokens * Math.max(p.input(), p.cacheWrite()) + maxOutputTokens * p.output())
                / PER_MILLION;
    }
}
