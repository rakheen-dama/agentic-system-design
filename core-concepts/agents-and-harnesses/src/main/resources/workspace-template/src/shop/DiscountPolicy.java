package shop;

import java.math.BigDecimal;
import java.util.Map;

/** Discount codes and how much of the subtotal each one takes off. */
public final class DiscountPolicy {

    private static final Map<String, BigDecimal> PERCENT_OFF = Map.of(
            "SAVE10", new BigDecimal("10"),
            "SAVE25", new BigDecimal("25"));

    /**
     * The share of the subtotal a code takes off, as a fraction: 0.10 for ten percent.
     * Unknown codes take nothing off.
     */
    public BigDecimal rateFor(String code) {
        if (code == null) {
            return BigDecimal.ZERO;
        }
        return PERCENT_OFF.getOrDefault(code, BigDecimal.ZERO);
    }
}
