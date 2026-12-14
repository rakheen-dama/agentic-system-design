package com.agenticsystemdesign.personalassistant.gateway;

import java.math.BigDecimal;
import java.math.RoundingMode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Money per budget key (a task, a user's day, a benchmark run), in Postgres so it holds across turns, workers and restarts.
 *
 * <p>Guarantee: a call is sent only after its worst case is reserved, and a reservation succeeds only if it fits:
 * the conditional UPDATE below matches no row otherwise, and the table's check constraint
 * ({@code reserved + spent <= limit}) makes an overspent row unrepresentable. Concurrent calls on one key can't both
 * take the last dollar.
 */
public class BudgetLedger {

    private static final Logger log = LoggerFactory.getLogger("llm.calls");

    private final JdbcClient jdbc;
    private final org.springframework.transaction.support.TransactionTemplate tx;

    public BudgetLedger(JdbcClient jdbc, org.springframework.transaction.support.TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.tx = tx;
    }

    /** Creates the key's budget if it has none. An existing budget keeps its limit (a task's cap is set once). */
    public void open(String key, BigDecimal limitUsd) {
        jdbc.sql("insert into budgets (budget_key, limit_usd) values (:k, :l) on conflict (budget_key) do nothing")
                .param("k", key).param("l", limitUsd).update();
    }

    /**
     * Reserves {@code worstCaseUsd} for one call, keyed by {@code callKey} (purpose, turn, step). A call retried after
     * its worker died finds its earlier reservation and reuses it, so a crash never leaves a reservation behind that
     * nothing will settle.
     *
     * @throws BudgetExceededException if the worst case doesn't fit (nothing is reserved then)
     */
    public void reserve(String key, String callKey, double worstCaseUsd) {
        tx.executeWithoutResult(status -> {
            int inserted = jdbc.sql("""
                            insert into budget_reservations (budget_key, call_key, usd) values (:k, :c, :w)
                            on conflict (budget_key, call_key) do nothing""")
                    .param("k", key).param("c", callKey).param("w", usd(worstCaseUsd)).update();
            if (inserted == 0) {
                return; // this call's earlier attempt still holds its reservation: it stands for this one
            }
            int updated = jdbc.sql("""
                            update budgets set reserved_usd = reserved_usd + :w
                            where budget_key = :k and reserved_usd + spent_usd + :w <= limit_usd""")
                    .param("k", key).param("w", usd(worstCaseUsd)).update();
            if (updated == 0) {
                throw new BudgetExceededException(key, worstCaseUsd); // rolls the reservation row back too
            }
        });
    }

    /**
     * Releases the call's reservation and records what it cost. The worst case errs high, so the cost fits; if a
     * provider counted more than the estimate, the row is capped at its limit and the excess is logged (the trace keeps
     * the real cost).
     */
    public void settle(String key, String callKey, double actualUsd) {
        BigDecimal actual = usd(actualUsd);
        tx.executeWithoutResult(status -> {
            BigDecimal reserved = jdbc.sql("""
                            delete from budget_reservations where budget_key = :k and call_key = :c returning usd""")
                    .param("k", key).param("c", callKey).query(BigDecimal.class).optional().orElse(BigDecimal.ZERO);
            int updated = jdbc.sql("""
                            update budgets set reserved_usd = reserved_usd - :r,
                                               spent_usd = least(spent_usd + :a, limit_usd - (reserved_usd - :r))
                            where budget_key = :k""")
                    .param("k", key).param("r", reserved).param("a", actual).update();
            if (updated == 0) {
                throw new IllegalStateException("no budget row for " + key);
            }
            if (actual.compareTo(reserved) > 0) {
                log.warn("budget={} call={} cost ${} above its reserved worst case ${}", key, callKey, actual,
                        reserved);
            }
        });
    }

    public BigDecimal spent(String key) {
        return jdbc.sql("select spent_usd from budgets where budget_key = :k").param("k", key)
                .query(BigDecimal.class).optional().orElse(BigDecimal.ZERO);
    }

    public BigDecimal left(String key) {
        return jdbc.sql("select limit_usd - spent_usd - reserved_usd from budgets where budget_key = :k")
                .param("k", key).query(BigDecimal.class).optional().orElse(BigDecimal.ZERO);
    }

    private static BigDecimal usd(double value) {
        return BigDecimal.valueOf(value).setScale(6, RoundingMode.CEILING);
    }
}
