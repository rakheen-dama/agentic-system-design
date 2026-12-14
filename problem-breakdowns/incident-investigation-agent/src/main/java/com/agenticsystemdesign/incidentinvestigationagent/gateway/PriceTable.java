package com.agenticsystemdesign.incidentinvestigationagent.gateway;

import com.agenticsystemdesign.incidentinvestigationagent.AgentProperties.Price;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ModelResponse.Usage;
import java.util.Map;

/**
 * Turns tokens into dollars, from {@code agent.pricing} (US dollars per million tokens). A model with no price is
 * refused: a zero price would switch the budget cap off.
 */
public class PriceTable {

    private static final double PER_MILLION = 1_000_000.0;

    private final Map<String, Price> prices;

    public PriceTable(Map<String, Price> prices) {
        this.prices = prices == null ? Map.of() : Map.copyOf(prices);
    }

    public Price priceOf(String model) {
        Price price = prices.get(model);
        if (price == null) {
            throw new IllegalStateException("No price for model '" + model + "': add it under agent.pricing");
        }
        return price;
    }

    /** Plain input, cache reads and cache writes each at their own rate, and the reply at the output rate. */
    public double cost(String model, Usage usage) {
        Price p = priceOf(model);
        int plain = Math.max(0, usage.inputTokens() - usage.cachedInputTokens() - usage.cacheWriteTokens());
        return (plain * p.input() + usage.cachedInputTokens() * p.cacheRead()
                + usage.cacheWriteTokens() * p.cacheWrite() + usage.outputTokens() * p.output()) / PER_MILLION;
    }

    /** The most one call can cost before it is sent: every input token at the dearest input rate, the whole reply. */
    public double worstCase(String model, int estimatedInputTokens, int maxOutputTokens) {
        Price p = priceOf(model);
        return (estimatedInputTokens * Math.max(p.input(), p.cacheWrite()) + maxOutputTokens * p.output())
                / PER_MILLION;
    }
}
