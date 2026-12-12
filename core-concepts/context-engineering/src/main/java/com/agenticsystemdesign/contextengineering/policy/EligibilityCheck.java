package com.agenticsystemdesign.contextengineering.policy;

import com.agenticsystemdesign.contextengineering.store.Store;
import com.agenticsystemdesign.contextengineering.store.Store.Order;
import com.agenticsystemdesign.contextengineering.store.Store.Product;

/**
 * Return eligibility, worked out in code. The lesson's "competing instructions" deep dive: exact date
 * calculations and required-field checks don't belong in the prompt. The model reads the result; it never decides
 * it, and a write tool ({@code start_return}) runs only when this says yes, whatever the model claims.
 *
 * <p>The rules mirror returns policy RET-v4: RET-1 (30 days, unused), RET-2 (60 days if damaged or faulty on
 * arrival), RET-3 (in-ear products need an unopened hygiene seal unless RET-2 applies).
 */
public class EligibilityCheck {

    public static final int STANDARD_DAYS = 30;
    public static final int DAMAGED_DAYS = 60;

    public enum Status { ELIGIBLE, NOT_ELIGIBLE, NEEDS_INFO }

    /**
     * @param rule      the clause that decides it
     * @param daysLeft  days left in that clause's window (negative: closed that many days ago)
     * @param reason    one sentence, written for the model and the audit log
     */
    public record Eligibility(Status status, String rule, int daysSinceDelivery, int daysLeft, String reason) {

        public boolean eligible() {
            return status == Status.ELIGIBLE;
        }
    }

    private final Store store;

    public EligibilityCheck(Store store) {
        this.store = store;
    }

    /** @param damagedOnArrival whether the store has a damage report on file (the form, not the model's reading) */
    public Eligibility evaluate(Order order, boolean damagedOnArrival) {
        Product product = store.product(order.productId()).orElseThrow();
        int days = order.deliveredDaysAgo();
        if (damagedOnArrival) {
            int left = DAMAGED_DAYS - days;
            return left >= 0
                    ? new Eligibility(Status.ELIGIBLE, "RET-2", days, left,
                    "Damage on arrival is reported and the 60-day RET-2 window has %d days left.".formatted(left))
                    : new Eligibility(Status.NOT_ELIGIBLE, "RET-2", days, left,
                    "Damage on arrival is reported, but the 60-day RET-2 window closed %d days ago.".formatted(-left));
        }
        int left = STANDARD_DAYS - days;
        if (left < 0) {
            int damagedLeft = DAMAGED_DAYS - days;
            String hint = damagedLeft >= 0
                    ? " If it arrived damaged or faulty, RET-2 allows %d more days.".formatted(damagedLeft) : "";
            return new Eligibility(Status.NOT_ELIGIBLE, "RET-1", days, left,
                    "The 30-day RET-1 window closed %d days ago.".formatted(-left) + hint);
        }
        if (product.category().equals("headphones-in-ear")) {
            return new Eligibility(Status.NEEDS_INFO, "RET-3", days, left,
                    "In the 30-day window, but in-ear products need an unopened hygiene seal (RET-3).");
        }
        return new Eligibility(Status.ELIGIBLE, "RET-1", days, left,
                "In the 30-day RET-1 window with %d days left, if unused and in its packaging.".formatted(left));
    }

    /** Both windows for an order, for the preloaded context: the model sees the arithmetic already done. */
    public String windows(Order order) {
        int days = order.deliveredDaysAgo();
        return "Return windows for %s: RET-1 (30 days) %s; RET-2 (60 days, damaged or faulty on arrival) %s."
                .formatted(order.id(), window(STANDARD_DAYS - days), window(DAMAGED_DAYS - days));
    }

    private static String window(int left) {
        return left >= 0 ? "open, %d days left".formatted(left) : "closed %d days ago".formatted(-left);
    }
}
