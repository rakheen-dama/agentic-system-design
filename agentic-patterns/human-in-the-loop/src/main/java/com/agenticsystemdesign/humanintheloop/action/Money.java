package com.agenticsystemdesign.humanintheloop.action;

import java.math.BigDecimal;
import java.util.Locale;

/** Pounds as people and the model write them, pence as the code counts them. */
public final class Money {

    private static final BigDecimal LARGEST = new BigDecimal(1_000_000);

    private Money() { }

    /** "£64.00" */
    public static String pounds(long pence) {
        return String.format(Locale.ROOT, "£%d.%02d", pence / 100, pence % 100);
    }

    /** @throws IllegalArgumentException unless it is an amount above zero with at most two decimals */
    static long pence(String amount) {
        try {
            BigDecimal pounds = new BigDecimal(amount.strip());
            // Compared before it is converted: 1e999999999 is a short text and a very long number.
            if (pounds.signum() > 0 && pounds.compareTo(LARGEST) <= 0 && pounds.stripTrailingZeros().scale() <= 2) {
                return pounds.movePointRight(2).longValueExact();
            }
        } catch (NumberFormatException e) {
            // Not a number at all: the same sentence.
        }
        throw new IllegalArgumentException("amount must be in pounds, above 0 and with at most two decimals");
    }
}
