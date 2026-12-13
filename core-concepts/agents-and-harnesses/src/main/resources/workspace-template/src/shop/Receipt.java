package shop;

import java.math.BigDecimal;

/** The receipt printed after checkout: one row per basket line, then the total charged. */
public final class Receipt {

    private Receipt() { }

    public static String render(Basket basket, BigDecimal total) {
        StringBuilder out = new StringBuilder();
        for (Basket.Line line : basket.lines()) {
            out.append(line.name()).append("  ").append(Money.format(line.amount())).append('\n');
        }
        return out.append("TOTAL  ").append(Money.format(total)).append('\n').toString();
    }
}
