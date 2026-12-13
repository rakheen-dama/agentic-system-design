package com.agenticsystemdesign.evals.shop;

import com.agenticsystemdesign.evals.evalset.Fixture;
import java.time.LocalDate;
import java.util.List;

/** Builds the three worlds the agent can run in (see {@link World}). */
public interface Worlds {

    /** A fresh, throwaway world for one eval trial: nothing it does is seen by anything else. */
    World fixture(Fixture fixture);

    /** The live shop: real orders, the real payment provider; refunds are recorded against the conversation. */
    World live(String conversationId);

    /**
     * Live reads, but payments only record what would have been refunded in {@code shadow_refunds}: DECLINED where
     * the live provider would decline (a closed card), SIMULATED otherwise, and a SIMULATED refund shows as REFUNDED
     * in this shadow world's orders from then on. There is no way to get the real payment provider from a shadow
     * world.
     */
    World shadow(String conversationId, String versionId);

    /**
     * A shadow world that sees what a live conversation saw when it started: these orders (its snapshot) and this
     * date, with the live policy library. Payments only record, as in {@link #shadow(String, String)}.
     */
    World shadow(String conversationId, String versionId, List<Order> snapshotOrders, LocalDate asOf);
}
