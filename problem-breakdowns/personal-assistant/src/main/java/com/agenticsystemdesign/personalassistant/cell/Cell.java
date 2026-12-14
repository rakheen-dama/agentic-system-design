package com.agenticsystemdesign.personalassistant.cell;

import com.agenticsystemdesign.personalassistant.broker.BrokerSession;
import java.util.function.Supplier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * One user's cell: what that user's agent runs with, and nothing else. Its database client logs in as the user's own
 * role ({@code cell_<id>}), which can connect to the user's database only; its broker session is bound to the user,
 * so every read and proposal it makes is the user's. Activities are built from a cell (one set per user, on the
 * user's task queue), so code running for Maya has no handle on Jordan's data, even by mistake.
 *
 * <p>Laptop stand-in for the lesson's VM per user: the boundary here is a database role and an object graph in one
 * JVM; production puts the cell in its own VM (own kernel) with its own database and network policy.
 */
public final class Cell {

    private final String userId;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final Supplier<BrokerSession> broker;

    Cell(String userId, JdbcClient jdbc, TransactionTemplate tx, Supplier<BrokerSession> broker) {
        this.userId = userId;
        this.jdbc = jdbc;
        this.tx = tx;
        this.broker = broker;
    }

    public String userId() {
        return userId;
    }

    /** The Temporal task queue whose worker is built from this cell. */
    public String taskQueue() {
        return taskQueue(userId);
    }

    public static String taskQueue(String userId) {
        return "cell-" + userId;
    }

    /** The user's database, as the user's role. */
    public JdbcClient jdbc() {
        return jdbc;
    }

    public TransactionTemplate tx() {
        return tx;
    }

    /** The broker, bound to this user: the only way the cell reaches a connected app, a website or an action. */
    public BrokerSession broker() {
        return broker.get();
    }
}
