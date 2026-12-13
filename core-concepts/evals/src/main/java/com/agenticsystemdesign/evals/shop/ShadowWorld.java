package com.agenticsystemdesign.evals.shop;

import java.time.LocalDate;

/**
 * A shadow run's world: the live shop's date, orders and policies (or a live conversation's snapshot of its orders
 * and date), with its own simulated refunds applied to the orders it reads, and payments that only record. Its
 * payments field is typed {@link DryRunPayments}, so a shadow world can't be built with the live provider in it.
 */
public record ShadowWorld(LocalDate today, Orders orders, PolicyLibrary policies, DryRunPayments payments)
        implements World { }
