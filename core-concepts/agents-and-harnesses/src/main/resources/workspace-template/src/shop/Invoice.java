package shop;

import java.math.BigDecimal;

/** The invoice summary emailed to business customers. */
public final class Invoice {

    private Invoice() { }

    public static String summary(String customer, BigDecimal total) {
        return "Invoice for " + customer + ": " + Money.format(total) + " due in 30 days";
    }
}
