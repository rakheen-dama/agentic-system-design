package com.agenticsystemdesign.humanintheloop.action;

/** @param rowVersion goes up with every change, whoever makes it: the agent's desk, the till, a reset */
public record Order(String id, String customer, int seats, String performanceId, long paidPence, long refundedPence,
                    int rowVersion) {

    public long leftPence() {
        return paidPence - refundedPence;
    }

    public String basis() {
        return id + "@" + rowVersion;
    }

    Order refund(long pence) {
        return new Order(id, customer, seats, performanceId, paidPence, refundedPence + pence, rowVersion + 1);
    }
}
