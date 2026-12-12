package shop;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** The amount the customer is charged: subtotal, less any discount, plus shipping. */
public final class Checkout {

    private final DiscountPolicy discounts = new DiscountPolicy();
    private final Shipping shipping = new Shipping();

    public BigDecimal total(Basket basket, String discountCode) {
        BigDecimal subtotal = basket.subtotal();
        BigDecimal discounted = subtotal.multiply(BigDecimal.ONE.subtract(discounts.rateFor(discountCode)));
        return discounted.add(shipping.feeFor(discounted)).setScale(2, RoundingMode.HALF_UP);
    }
}
