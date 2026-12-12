package shop;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** How amounts are shown to customers: two decimals. */
public final class Money {

    private Money() { }

    public static String format(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.DOWN).toPlainString();
    }
}
