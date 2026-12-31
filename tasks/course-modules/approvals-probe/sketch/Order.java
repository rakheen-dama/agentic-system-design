package com.agenticsystemdesign.approvals;

/** Whole pounds. The version goes up with every change. */
public record Order(String id, String customer, int seats, int paid, int refunded, int version) {

    /** For the prompt. */
    @Override
    public String toString() {
        return "%s: %s, %d seats, paid £%d (£%d a seat), refunded so far £%d"
                .formatted(id, customer, seats, paid, paid / seats, refunded);
    }
}
