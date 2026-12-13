package billing;

import java.math.BigDecimal;

/** Billing's copy of the shipping rule. Owned by the billing team: a separate project and a separate review. */
public final class Shipping {

    public static final BigDecimal FREE_FROM = new BigDecimal("50.00");

    public static boolean shipsFree(BigDecimal amount) {
        return amount.compareTo(FREE_FROM) > 0;
    }
}
