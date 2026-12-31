package com.agenticsystemdesign.approvals;

/** Whole pounds. The version goes up with every change. */
public record Order(String id, String customer, int seats, int paid, int refunded, int version) {

    private static final int UNASKED = 50;

    /** In all, so that small refunds can't add up to a big one. */
    boolean needsAPerson(double pounds) {
        return pounds > UNASKED - refunded;
    }

    boolean has(double pounds) {
        return pounds >= 1 && pounds <= paid - refunded;
    }

    String tooMuch() {
        return "NOT DONE, nothing was refunded. A refund is between £1 and the £" + (paid - refunded) + " left on this order.";
    }

    @Override
    public String toString() {
        return "%s: %s, %d seats, paid £%d (£%d a seat), refunded so far £%d"
                .formatted(id, customer, seats, paid, paid / seats, refunded);
    }
}
