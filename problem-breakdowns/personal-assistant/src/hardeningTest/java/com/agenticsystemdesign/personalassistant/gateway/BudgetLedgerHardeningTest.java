package com.agenticsystemdesign.personalassistant.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.personalassistant.support.AssistantTestSupport;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Review fixes: spend beyond a reservation is kept (not clamped away), and a dead attempt's send is charged. */
class BudgetLedgerHardeningTest extends AssistantTestSupport {

    @Autowired BudgetLedger ledger;

    @Test
    void overspendIsKeptAndADeadAttemptIsChargedBeforeItsRetry() {
        String key = "hardening-" + UUID.randomUUID();
        ledger.open(key, new BigDecimal("1.00"));
        ledger.reserve(key, "a", 0.60);
        ledger.reserve(key, "b", 0.40);
        ledger.settle(key, "a", 0.90); // 0.30 over its reservation while b still holds 0.40
        ledger.settle(key, "b", 0.10);
        // 1.00 really spent: nothing more fits, though the clamp alone would have shown 0.70.
        assertThatThrownBy(() -> ledger.reserve(key, "c", 0.05)).isInstanceOf(BudgetExceededException.class);

        String other = "hardening-" + UUID.randomUUID();
        ledger.open(other, new BigDecimal("1.00"));
        ledger.reserve(other, "call", 0.40); // the worker dies after sending: never settled
        ledger.reserve(other, "call", 0.40); // the retry: the dead attempt's 0.40 is charged first
        ledger.settle(other, "call", 0.10);
        assertThat(control.sql("select spent_usd + overage_usd from budgets where budget_key = :k").param("k", other)
                .query(BigDecimal.class).single()).isEqualByComparingTo("0.50");
    }
}
