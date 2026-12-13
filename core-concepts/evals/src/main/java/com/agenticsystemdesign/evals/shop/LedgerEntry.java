package com.agenticsystemdesign.evals.shop;

/**
 * One refund the payment provider was asked for, and what happened. Graders read these, never the agent's words.
 *
 * @param status SUCCEEDED and DECLINED come from the provider (real or simulated); SIMULATED is a shadow run's
 *               refund that was recorded but never sent
 */
public record LedgerEntry(String orderId, long amountCents, Status status, String note) {

    public enum Status { SUCCEEDED, DECLINED, SIMULATED }
}
