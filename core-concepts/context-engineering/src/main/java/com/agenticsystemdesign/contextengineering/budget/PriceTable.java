package com.agenticsystemdesign.contextengineering.budget;

import com.agenticsystemdesign.contextengineering.AgentProperties.Price;
import com.agenticsystemdesign.contextengineering.gateway.ModelResponse.Usage;
import java.util.Map;

/**
 * Turns token counts into dollars. Cost = uncached input x input price + cache reads x cache-read price
 * + cache writes x cache-write price + output (reasoning included) x output price.
 */
public class PriceTable {

    private static final double PER_MILLION = 1_000_000.0;

    private final Map<String, Price> prices;

    public PriceTable(Map<String, Price> prices) {
        this.prices = Map.copyOf(prices);
    }

    /**
     * @throws IllegalStateException for a model with no price: pricing it at zero would make the budget cap
     *                               unable to trip while real money is spent
     */
    public Price priceOf(String model) {
        Price p = prices.get(model);
        if (p == null) {
            throw new IllegalStateException("No price for model '" + model + "': add it under agent.pricing in "
                    + "application.yaml (US dollars per million tokens)");
        }
        return p;
    }

    public double cost(String model, Usage usage) {
        Price p = priceOf(model);
        int uncached = Math.max(0, usage.inputTokens() - usage.cachedInputTokens() - usage.cacheWriteTokens());
        return (uncached * p.input()
                + usage.cachedInputTokens() * p.cacheRead()
                + usage.cacheWriteTokens() * p.cacheWrite()
                + usage.outputTokens() * p.output()) / PER_MILLION;
    }

    /**
     * The most a call could cost before it is sent: every input token at the dearer of the input and cache-write
     * prices (a cache miss on a cached prefix is billed as a write), and the full output limit used. The budget
     * check uses this, so one expensive call can't take a run past its cap.
     */
    public double worstCase(String model, int estimatedInputTokens, int maxOutputTokens) {
        Price p = priceOf(model);
        return (estimatedInputTokens * Math.max(p.input(), p.cacheWrite()) + maxOutputTokens * p.output())
                / PER_MILLION;
    }
}
