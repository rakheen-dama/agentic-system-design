package com.agenticsystemdesign.evals.shop;

import java.time.LocalDate;

/**
 * A shadow run's world: a live conversation's date and orders, the live policies, and payments typed
 * {@link DryRunPayments}, so a shadow world can't be built with the live provider in it.
 */
public record ShadowWorld(LocalDate today, Orders orders, PolicyLibrary policies, DryRunPayments payments)
        implements World { }
