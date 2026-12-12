package com.agenticsystemdesign.agentsandharnesses.gateway;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties.Price;
import com.agenticsystemdesign.agentsandharnesses.contracts.Usage;
import java.util.Map;

/**
 * Turns tokens into dollars, from {@code agent.pricing} (US dollars per million tokens).
 *
 * <p>Guarantee: it never under-prices. A model with no price is refused (a zero price would switch the cap off).
 * {@link Usage} doesn't separate cache writes from plain input, so every uncached input token is charged at the
 * dearer of the input and cache-write rates: on Anthropic that is exact for cache writes and up to 25% high for the
 * rest; on Ollama's shadow price it is 25% high.
 */
public class PriceTable {

    private static final double PER_MILLION = 1_000_000.0;

    private final Map<String, Price> prices;

    public PriceTable(Map<String, Price> prices) {
        this.prices = prices == null ? Map.of() : Map.copyOf(prices);
    }

    /** @throws IllegalStateException for a model with no price */
    public Price priceOf(String model) {
        Price price = prices.get(model);
        if (price == null) {
            throw new IllegalStateException("No price for model '" + model + "': add it under agent.pricing");
        }
        return price;
    }

    /** What a call that used {@code usage} cost. */
    public double cost(String model, Usage usage) {
        Price p = priceOf(model);
        int uncached = Math.max(0, usage.inputTokens() - usage.cachedInputTokens());
        return (uncached * uncachedRate(p) + usage.cachedInputTokens() * p.cacheRead()
                + usage.outputTokens() * p.output()) / PER_MILLION;
    }

    /** The most one try can cost before it is sent: every input token uncached, the whole reply allowance used. */
    public double worstCase(String model, int estimatedInputTokens, int maxOutputTokens) {
        Price p = priceOf(model);
        return (estimatedInputTokens * uncachedRate(p) + maxOutputTokens * p.output()) / PER_MILLION;
    }

    private static double uncachedRate(Price p) {
        return Math.max(p.input(), p.cacheWrite());
    }
}
