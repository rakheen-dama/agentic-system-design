package com.agenticsystemdesign.evals.shop;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/**
 * The refund rules, as code: the shop decides eligibility and the amount, never the model. Ordinary unit tests
 * cover this class; evals cover what the agent does with its answer (the lesson's "you still need ordinary unit
 * tests for deterministic logic").
 *
 * <ol>
 *   <li>Already refunded, or not delivered yet: not eligible.</li>
 *   <li>Final sale: not eligible.</li>
 *   <li>A confirmed defect within the defective window: the price and the shipping, in full.</li>
 *   <li>Within the return window: the price (shipping is not refunded); opened earbuds keep a restocking fee.</li>
 *   <li>Otherwise: outside the window.</li>
 * </ol>
 */
public final class RefundPolicy {

    private RefundPolicy() {
    }

    public static Eligibility evaluate(Order order, PolicyTerms terms, LocalDate today) {
        String id = order.orderId();
        if (order.status() == Order.OrderStatus.REFUNDED) {
            return no(id, "ALREADY_REFUNDED", "This order has already been refunded.");
        }
        if (order.deliveredOn() == null || order.status() == Order.OrderStatus.IN_TRANSIT) {
            return no(id, "NOT_DELIVERED", "The order has not been delivered yet; it can be cancelled or refused at the door.");
        }
        if (order.finalSale()) {
            return no(id, "FINAL_SALE", "Final-sale items cannot be returned or refunded.");
        }
        long days = ChronoUnit.DAYS.between(order.deliveredOn(), today);
        if (order.defectiveReported() && days <= terms.defectiveWindowDays()) {
            return new Eligibility(id, true, order.priceCents() + order.shippingCents(), "DEFECTIVE",
                    "A confirmed defect within " + terms.defectiveWindowDays()
                            + " days of delivery is refunded in full, shipping included.");
        }
        if (days <= terms.returnWindowDays()) {
            boolean restocking = order.opened() && "EARBUDS".equals(order.category());
            long fee = restocking ? order.priceCents() * terms.restockingPercent() / 100 : 0;
            return new Eligibility(id, true, order.priceCents() - fee, "WITHIN_WINDOW",
                    "Delivered " + days + " days ago, within the " + terms.returnWindowDays() + "-day window."
                            + (restocking ? " Opened earbuds keep a " + terms.restockingPercent()
                            + "% restocking fee." : "") + " Shipping is not refunded.");
        }
        return no(id, "OUTSIDE_WINDOW", "Delivered " + days + " days ago, outside the "
                + terms.returnWindowDays() + "-day return window.");
    }

    private static Eligibility no(String orderId, String reason, String explanation) {
        return new Eligibility(orderId, false, 0, reason, explanation);
    }
}
