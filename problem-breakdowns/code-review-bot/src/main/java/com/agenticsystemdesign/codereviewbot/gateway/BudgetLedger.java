package com.agenticsystemdesign.codereviewbot.gateway;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Two budgets per review ({@code budgets}, one row per {@link Pot}): one for the investigation, one for checking its
 * findings. In Postgres, so they hold across parallel verifiers, workers and restarts.
 *
 * <p>Guarantee: a call is sent only after its worst case is reserved, and a reservation succeeds only while its pot is
 * OPEN, the worst case fits under that pot's cap and the call count is under its maximum: the conditional UPDATE below
 * matches no row otherwise. Parallel verifiers can't both take the last dollar, the reviewer can't take the verifier's,
 * and a closed review refuses every new call.
 */
public class BudgetLedger {

    /** What a budget row says now. */
    public record Snapshot(BigDecimal capUsd, BigDecimal reservedUsd, BigDecimal spentUsd, int modelCalls,
                           int maxModelCalls, String status) {

        public boolean open() {
            return "OPEN".equals(status);
        }

        /** Spent plus reserved, as a share of the cap (the soft limit compares this with its fraction). */
        public double usedFraction() {
            return capUsd.signum() == 0 ? 1.0
                    : spentUsd.add(reservedUsd).doubleValue() / capUsd.doubleValue();
        }
    }

    /** Who a reservation is for, recorded on its {@code model_calls} row. */
    public record Caller(String reviewId, String callKey, Role role, String author, String provider,
                         String model) { }

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;

    public BudgetLedger(JdbcClient jdbc, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.tx = tx;
    }

    /** Opens one pot; an existing one keeps its cap (a delivery may arrive twice). */
    public void open(String reviewId, Pot pot, BigDecimal capUsd, int maxModelCalls) {
        jdbc.sql("""
                        insert into budgets (review_id, pot, cap_usd, max_model_calls) values (:i, :p, :c, :m)
                        on conflict (review_id, pot) do nothing""")
                .param("i", reviewId).param("p", pot.name()).param("c", capUsd).param("m", maxModelCalls).update();
    }

    /**
     * Reserves {@code worstCaseUsd} for one call and counts it; returns the id of its {@code model_calls} row. A call
     * key still RESERVED belongs to an attempt whose worker died, maybe after the provider took the request: it is
     * charged its reservation (ABANDONED) before this attempt reserves its own.
     *
     * @throws BudgetExceededException if the row refuses (nothing is reserved then)
     */
    public long reserve(Caller c, double worstCaseUsd) {
        BigDecimal worst = usd(worstCaseUsd);
        // Its own transaction: a refused reservation below must not undo the charge for the dead attempt.
        tx.executeWithoutResult(status -> jdbc.sql("""
                        update model_calls set outcome = 'ABANDONED', cost_usd = reserved_usd
                        where review_id = :i and call_key = :k and outcome = 'RESERVED'
                        returning reserved_usd""")
                .param("i", c.reviewId()).param("k", c.callKey()).query(BigDecimal.class).list()
                .forEach(stale -> charge(c.reviewId(), c.role().pot().name(), stale, stale)));
        return tx.execute(status -> {
            int updated = jdbc.sql("""
                            update budgets set reserved_usd = reserved_usd + :w, model_calls = model_calls + 1
                            where review_id = :i and pot = :p and status = 'OPEN'
                              and spent_usd + reserved_usd + :w <= cap_usd
                              and model_calls < max_model_calls""")
                    .param("i", c.reviewId()).param("p", c.role().pot().name()).param("w", worst).update();
            if (updated == 0) {
                throw new BudgetExceededException(c.reviewId(), whyRefused(c.reviewId(), c.role().pot()),
                        worstCaseUsd);
            }
            return jdbc.sql("""
                            insert into model_calls (review_id, pot, call_key, role, author, provider, model,
                                                     reserved_usd)
                            values (:i, :p, :k, :role, :author, :provider, :model, :w) returning id""")
                    .param("i", c.reviewId()).param("p", c.role().pot().name())
                    .param("k", c.callKey()).param("role", c.role().name())
                    .param("author", c.author()).param("provider", c.provider()).param("model", c.model())
                    .param("w", worst).query(Long.class).single();
        });
    }

    /**
     * Settles one reservation: releases it and records what the call cost. A reservation already charged as
     * ABANDONED (a retry got there first) is left alone. The worst case errs high, so the cost normally fits; a
     * provider that counted more is charged in full (spent may then pass the cap; the next reservation fails).
     */
    public void settle(long callId, String outcome, ModelResponse.Usage usage, double costUsd, long latencyMs) {
        BigDecimal cost = usd(costUsd);
        tx.executeWithoutResult(status -> jdbc.sql("""
                        update model_calls set outcome = :o, cost_usd = :c, latency_ms = :l, input_tokens = :in,
                               output_tokens = :out, cached_tokens = :cached, reasoning_tokens = :reasoning
                        where id = :id and outcome = 'RESERVED'
                        returning review_id, pot, reserved_usd""")
                .param("id", callId).param("o", outcome).param("c", cost).param("l", latencyMs)
                .param("in", usage.inputTokens()).param("out", usage.outputTokens())
                .param("cached", usage.cachedInputTokens()).param("reasoning", usage.reasoningTokens())
                .query((rs, n) -> {
                    charge(rs.getString(1), rs.getString(2), rs.getBigDecimal(3), cost);
                    return true;
                }).list());
    }

    /** The hard limit, both pots: no call is reserved after this. Calls in flight still settle. */
    public void close(String reviewId) {
        jdbc.sql("update budgets set status = 'CLOSED' where review_id = :i")
                .param("i", reviewId).update();
    }

    public Optional<Snapshot> snapshot(String reviewId, Pot pot) {
        return jdbc.sql("""
                        select cap_usd, reserved_usd, spent_usd, model_calls, max_model_calls, status
                        from budgets where review_id = :i and pot = :p""")
                .param("i", reviewId).param("p", pot.name())
                .query((rs, n) -> new Snapshot(rs.getBigDecimal(1), rs.getBigDecimal(2), rs.getBigDecimal(3),
                        rs.getInt(4), rs.getInt(5), rs.getString(6)))
                .optional();
    }

    private void charge(String reviewId, String pot, BigDecimal reserved, BigDecimal actual) {
        jdbc.sql("""
                        update budgets set reserved_usd = greatest(0, reserved_usd - :r), spent_usd = spent_usd + :a
                        where review_id = :i and pot = :p""")
                .param("i", reviewId).param("p", pot).param("r", reserved).param("a", actual).update();
    }

    private BudgetExceededException.Reason whyRefused(String reviewId, Pot pot) {
        return snapshot(reviewId, pot).map(s -> {
            if (!s.open()) {
                return BudgetExceededException.Reason.CLOSED;
            }
            if (s.modelCalls() >= s.maxModelCalls()) {
                return BudgetExceededException.Reason.MODEL_CALLS;
            }
            return BudgetExceededException.Reason.MONEY;
        }).orElse(BudgetExceededException.Reason.NO_BUDGET);
    }

    private static BigDecimal usd(double value) {
        return BigDecimal.valueOf(value).setScale(6, RoundingMode.CEILING);
    }
}
