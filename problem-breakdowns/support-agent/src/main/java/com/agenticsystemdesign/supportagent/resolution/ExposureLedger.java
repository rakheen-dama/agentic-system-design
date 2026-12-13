package com.agenticsystemdesign.supportagent.resolution;

import com.agenticsystemdesign.supportagent.AgentProperties;
import java.math.BigDecimal;
import java.time.YearMonth;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Account-level exposure: what a customer may receive in refunds without a rep, per calendar month
 * ({@code refund_exposure}).
 *
 * <p>Guarantee: a reservation succeeds only if it fits. The conditional UPDATE matches no row otherwise, and the
 * table's check ({@code used_usd <= limit_usd}) makes an overspent month unrepresentable, so concurrent cases can't
 * both take the last dollar. The row is keyed by customer and month, never by case: a new chat finds the same row.
 */
@Component
class ExposureLedger {

    private final JdbcClient jdbc;
    private final BigDecimal monthlyLimitUsd;

    ExposureLedger(JdbcClient jdbc, AgentProperties properties) {
        this.jdbc = jdbc;
        this.monthlyLimitUsd = properties.resolution().monthlyExposureUsd();
    }

    /** Reserves {@code amountUsd} in the customer's month; false (nothing reserved) if it doesn't fit. */
    boolean reserve(String customerId, YearMonth period, BigDecimal amountUsd) {
        jdbc.sql("""
                        insert into refund_exposure (customer_id, period, limit_usd) values (:c, :p, :limit)
                        on conflict (customer_id, period) do nothing""")
                .param("c", customerId).param("p", period.toString()).param("limit", monthlyLimitUsd).update();
        return jdbc.sql("""
                        update refund_exposure set used_usd = used_usd + :amt
                        where customer_id = :c and period = :p and used_usd + :amt <= limit_usd""")
                .param("c", customerId).param("p", period.toString()).param("amt", amountUsd).update() == 1;
    }

    /** The customer's limit for the month (the configured default until a row exists). */
    BigDecimal limit(String customerId, YearMonth period) {
        return jdbc.sql("select limit_usd from refund_exposure where customer_id = :c and period = :p")
                .param("c", customerId).param("p", period.toString()).query(BigDecimal.class).optional()
                .orElse(monthlyLimitUsd);
    }

    /**
     * Gives back what the action reserved, and forgets that it did, in the caller's transaction: run it with the move
     * to FAILED, and it releases once.
     */
    void releaseFor(String actionId) {
        jdbc.sql("""
                        update refund_exposure e set used_usd = e.used_usd - a.amount_usd
                        from actions a
                        where a.action_id = :id and a.exposure_period is not null
                          and e.customer_id = a.customer_id and e.period = a.exposure_period""")
                .param("id", actionId).update();
        jdbc.sql("update actions set exposure_period = null where action_id = :id").param("id", actionId).update();
    }
}
