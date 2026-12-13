package com.agenticsystemdesign.evals.agent;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Money as the model sees it ("$75.65") and as the shop keeps it (7565 cents). */
public final class Dollars {

    private Dollars() {
    }

    public static String format(long cents) {
        return "$" + BigDecimal.valueOf(cents).movePointLeft(2).setScale(2, RoundingMode.UNNECESSARY).toPlainString();
    }

    /** @throws ArithmeticException for an amount with more than two decimals (fractions of a cent) */
    static long toCents(BigDecimal dollars) {
        return dollars.movePointRight(2).setScale(0, RoundingMode.UNNECESSARY).longValueExact();
    }
}
