package com.agenticsystemdesign.evals.shop;

import java.time.LocalDate;

/**
 * One order in the shop.
 *
 * @param category          HEADPHONES, EARBUDS, AMP or CABLE (opened earbuds carry a restocking fee)
 * @param deliveredOn       null while in transit
 * @param finalSale         clearance: never refundable
 * @param opened            the box was opened
 * @param defectiveReported the customer reported a defect and support confirmed it
 */
public record Order(String orderId, String customerId, String item, String category, long priceCents,
                    long shippingCents, LocalDate deliveredOn, boolean finalSale, boolean opened,
                    boolean defectiveReported, OrderStatus status) {

    public enum OrderStatus { IN_TRANSIT, DELIVERED, REFUNDED }

    /** This order after a refund went through: how a fixture or a shadow world shows it from then on. */
    public Order refunded() {
        return new Order(orderId, customerId, item, category, priceCents, shippingCents, deliveredOn, finalSale, opened,
                defectiveReported, OrderStatus.REFUNDED);
    }
}
