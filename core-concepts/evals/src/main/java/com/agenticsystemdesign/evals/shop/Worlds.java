package com.agenticsystemdesign.evals.shop;

import com.agenticsystemdesign.evals.EvalsProperties;
import com.agenticsystemdesign.evals.evalset.Fixture;
import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Builds the three worlds the agent can run in (see {@link World}). Which payments a world gets is decided here, by
 * type: a fixture world keeps its ledger in memory, a shadow world gets {@link DryRunPayments} (with
 * {@link ShadowOrders}, so its simulated refunds show in the orders it reads), and only {@link #live} builds a
 * {@link LiveWorld}, the one class whose payments reach the provider.
 */
@Component
public class Worlds {

    private final ShopStore store;
    private final JdbcClient jdbc;
    private final TransactionOperations tx;
    private final EvalsProperties props;

    public Worlds(ShopStore store, JdbcClient jdbc, TransactionOperations tx, EvalsProperties props) {
        this.store = store;
        this.jdbc = jdbc;
        this.tx = tx;
        this.props = props;
    }

    /** A fresh, throwaway world for one eval trial: nothing it does is seen by anything else. */
    public World fixture(Fixture fixture) {
        List<PolicyDoc> library = store.all(); // read once: from here on the trial's world is memory only
        return new FixtureWorld(fixture, () -> library);
    }

    /** The live shop: real orders, the real payment provider; refunds are recorded against the conversation. */
    public World live(String conversationId) {
        return new LiveWorld(props.shop().today(), store, jdbc, tx, conversationId);
    }

    /** Live reads; payments only record what would have been refunded (see {@link DryRunPayments}). */
    public World shadow(String conversationId, String versionId) {
        return shadow(props.shop().today(), store, conversationId, versionId);
    }

    /** A shadow world that sees what a live conversation saw when it started: its snapshot orders and date. */
    public World shadow(String conversationId, String versionId, List<Order> snapshotOrders, LocalDate asOf) {
        return shadow(asOf, new SnapshotOrders(snapshotOrders), conversationId, versionId);
    }

    private World shadow(LocalDate today, World.Orders orders, String conversationId, String versionId) {
        ShadowOrders shadowOrders = new ShadowOrders(orders);
        return new ShadowWorld(today, shadowOrders, store,
                new DryRunPayments(store, shadowOrders, conversationId, versionId));
    }
}
