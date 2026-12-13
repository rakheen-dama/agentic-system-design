package com.agenticsystemdesign.agentsandharnesses.gateway;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties.Price;
import com.agenticsystemdesign.agentsandharnesses.contracts.Usage;
import java.util.Map;

/**
 * Turns tokens into dollars, from {@code agent.pricing} (US dollars per million tokens).
 *
 * <p>Guarantees: a call is charged exactly what its tokens cost, each kind at its own rate (plain input, cache
 * read, cache write, output), and a try's worst case is never below what it can cost. A model with no price is
 * refused (a zero price would switch the cap off).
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

    /**
     * What a call that used {@code usage} cost: plain input at the input rate, cache reads and cache writes at theirs
     * (both are part of {@code inputTokens}), and the reply at the output rate.
     */
    public double cost(String model, Usage usage) {
        Price p = priceOf(model);
        int plain = Math.max(0, usage.inputTokens() - usage.cachedInputTokens() - usage.cacheWriteTokens());
        return (plain * p.input() + usage.cachedInputTokens() * p.cacheRead()
                + usage.cacheWriteTokens() * p.cacheWrite() + usage.outputTokens() * p.output()) / PER_MILLION;
    }

    /**
     * The most one try can cost before it is sent: every input token at the dearest input rate (a try may write the
     * whole prompt to the cache), and the whole reply allowance used.
     */
    public double worstCase(String model, int estimatedInputTokens, int maxOutputTokens) {
        Price p = priceOf(model);
        return (estimatedInputTokens * Math.max(p.input(), p.cacheWrite()) + maxOutputTokens * p.output())
                / PER_MILLION;
    }
}
