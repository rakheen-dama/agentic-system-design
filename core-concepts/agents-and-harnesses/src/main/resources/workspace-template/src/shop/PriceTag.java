package shop;

import java.math.BigDecimal;

/** Shelf labels: the price per unit, e.g. "12.99 / kg". */
public final class PriceTag {

    private PriceTag() { }

    public static String label(BigDecimal unitPrice, String unit) {
        return Money.format(unitPrice) + " / " + unit;
    }
}
