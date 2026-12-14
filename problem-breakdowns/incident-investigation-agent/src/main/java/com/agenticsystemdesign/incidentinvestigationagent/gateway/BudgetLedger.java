package com.agenticsystemdesign.incidentinvestigationagent.gateway;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * One budget per investigation ({@code budgets}), charged by every role: the lead, its subagents, the verifier, the
 * summarizer and the notes job. In Postgres, so it holds across parallel child workflows, workers and restarts.
 *
 * <p>Guarantee: a call is sent only after its worst case is reserved, and a reservation succeeds only while the row
 * is OPEN, the worst case fits under the cap and the call count is under its maximum: the conditional UPDATE below
 * matches no row otherwise. Parallel subagents can't both take the last dollar, and a closed budget (the hard
 * limit) refuses every new call.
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
    public record Caller(String investigationId, String callKey, Role role, String author, String provider,
                         String model) { }

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;

    public BudgetLedger(JdbcClient jdbc, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.tx = tx;
    }

    /** Creates the investigation's budget; an existing one keeps its cap (intake may run twice for one alert). */
    public void open(String investigationId, BigDecimal capUsd, int maxModelCalls) {
        jdbc.sql("""
                        insert into budgets (investigation_id, cap_usd, max_model_calls) values (:i, :c, :m)
                        on conflict (investigation_id) do nothing""")
                .param("i", investigationId).param("c", capUsd).param("m", maxModelCalls).update();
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
                        where investigation_id = :i and call_key = :k and outcome = 'RESERVED'
                        returning reserved_usd""")
                .param("i", c.investigationId()).param("k", c.callKey()).query(BigDecimal.class).list()
                .forEach(stale -> charge(c.investigationId(), stale, stale)));
        return tx.execute(status -> {
            int updated = jdbc.sql("""
                            update budgets set reserved_usd = reserved_usd + :w, model_calls = model_calls + 1
                            where investigation_id = :i and status = 'OPEN'
                              and spent_usd + reserved_usd + :w <= cap_usd
                              and model_calls < max_model_calls""")
                    .param("i", c.investigationId()).param("w", worst).update();
            if (updated == 0) {
                throw new BudgetExceededException(c.investigationId(), whyRefused(c.investigationId(), worst),
                        worstCaseUsd);
            }
            return jdbc.sql("""
                            insert into model_calls (investigation_id, call_key, role, author, provider, model,
                                                     reserved_usd)
                            values (:i, :k, :role, :author, :provider, :model, :w) returning id""")
                    .param("i", c.investigationId()).param("k", c.callKey()).param("role", c.role().name())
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
                        returning investigation_id, reserved_usd""")
                .param("id", callId).param("o", outcome).param("c", cost).param("l", latencyMs)
                .param("in", usage.inputTokens()).param("out", usage.outputTokens())
                .param("cached", usage.cachedInputTokens()).param("reasoning", usage.reasoningTokens())
                .query((rs, n) -> {
                    charge(rs.getString(1), rs.getBigDecimal(2), cost);
                    return true;
                }).list());
    }

    /** The hard limit: no call is reserved after this. Calls in flight still settle. */
    public void close(String investigationId) {
        jdbc.sql("update budgets set status = 'CLOSED' where investigation_id = :i")
                .param("i", investigationId).update();
    }

    public Optional<Snapshot> snapshot(String investigationId) {
        return jdbc.sql("""
                        select cap_usd, reserved_usd, spent_usd, model_calls, max_model_calls, status
                        from budgets where investigation_id = :i""")
                .param("i", investigationId)
                .query((rs, n) -> new Snapshot(rs.getBigDecimal(1), rs.getBigDecimal(2), rs.getBigDecimal(3),
                        rs.getInt(4), rs.getInt(5), rs.getString(6)))
                .optional();
    }

    private void charge(String investigationId, BigDecimal reserved, BigDecimal actual) {
        jdbc.sql("""
                        update budgets set reserved_usd = greatest(0, reserved_usd - :r), spent_usd = spent_usd + :a
                        where investigation_id = :i""")
                .param("i", investigationId).param("r", reserved).param("a", actual).update();
    }

    private BudgetExceededException.Reason whyRefused(String investigationId, BigDecimal worst) {
        return snapshot(investigationId).map(s -> {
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
