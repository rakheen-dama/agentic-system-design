package shop;

import java.math.BigDecimal;

/** Orders of FREE_FROM or more ship free; smaller orders pay a flat fee. */
public final class Shipping {

    public static final BigDecimal FREE_FROM = new BigDecimal("50.00");
    public static final BigDecimal FLAT_FEE = new BigDecimal("4.99");

    public BigDecimal feeFor(BigDecimal amount) {
        return amount.compareTo(FREE_FROM) > 0 ? BigDecimal.ZERO : FLAT_FEE;
    }
}
