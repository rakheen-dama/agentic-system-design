package com.agenticsystemdesign.memory.log;

import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The only way to write, one for each login that may. Every transaction starts by taking the customer's lock, so
 * two of them can't change one customer at once, and none ends in a deadlock. Ask the model before, never inside.
 */
public final class Tx {

    private final JdbcClient db;
    private final TransactionTemplate transactions;

    public Tx(DataSource login) {
        this.db = JdbcClient.create(login);
        this.transactions = new TransactionTemplate(new JdbcTransactionManager(login));
    }

    /** Does the work in one transaction that has the customer's lock. Inside another one of this login it joins that. */
    public <T> T inTransaction(String customer, Function<JdbcClient, T> work) {
        return transactions.execute(status -> {
            db.sql("select pg_advisory_xact_lock(hashtextextended(:customer, 0))").param("customer", customer)
                    .query().singleRow();
            return work.apply(db);
        });
    }
}
