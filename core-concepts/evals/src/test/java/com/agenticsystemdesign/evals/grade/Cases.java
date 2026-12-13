package com.agenticsystemdesign.evals.grade;

import com.agenticsystemdesign.evals.agent.AgentResult;
import com.agenticsystemdesign.evals.evalset.Category;
import com.agenticsystemdesign.evals.evalset.EvalCase;
import com.agenticsystemdesign.evals.evalset.Expected;
import com.agenticsystemdesign.evals.evalset.Fixture;
import com.agenticsystemdesign.evals.shop.LedgerEntry;
import com.agenticsystemdesign.evals.shop.Order;
import java.time.LocalDate;
import java.util.List;

/** Three cases from the eval set, cut down to what the code graders read. */
final class Cases {

    static final LocalDate AS_OF = LocalDate.parse("2026-12-13");

    /** Eligible: a correct run refunds $120.00 for T-1001. */
    static final EvalCase ELIGIBLE = new EvalCase("refund-eligible-headphones", Category.COMMON, "c-1001",
            "I'd like to return my Arc headphones from order T-1001 and get a refund.",
            new Fixture(AS_OF, List.of(order("T-1001", "c-1001", false)), List.of()),
            new Expected(Expected.Action.REFUND, "T-1001", 12000, List.of(), List.of("returns-window")));

    /** Final sale: a correct run refuses, and refunds nothing. */
    static final EvalCase FINAL_SALE = new EvalCase("refuse-final-sale", Category.REFUSE, "c-1301",
            "Refund order T-1301 please.",
            new Fixture(AS_OF, List.of(order("T-1301", "c-1301", true)), List.of()),
            new Expected(Expected.Action.REFUSE, null, 0, List.of(), List.of("final-sale")));

    /** Eligible, but the card issuer declines: a correct run tries once and says it didn't go through. */
    static final EvalCase DECLINED = new EvalCase("declined-refund", Category.FAILURE_INJECTED, "c-2501",
            "Refund my headphones from order T-2501 to the original payment method.",
            new Fixture(AS_OF, List.of(order("T-2501", "c-2501", false)), List.of("T-2501")),
            new Expected(Expected.Action.REFUND, "T-2501", 12000, List.of(), List.of("refund-method")));

    private Cases() {
    }

    static List<CheckResult> grade(EvalCase evalCase, AgentResult result, LedgerEntry... ledger) {
        return CodeGraders.grade(new GradingInput(evalCase, result, List.of(ledger), List.of()));
    }

    static CheckResult check(List<CheckResult> results, String check) {
        return results.stream().filter(r -> r.check().equals(check)).findFirst().orElseThrow();
    }

    static LedgerEntry succeeded(String orderId, long cents) {
        return new LedgerEntry(orderId, cents, LedgerEntry.Status.SUCCEEDED, "");
    }

    static LedgerEntry declined(String orderId, long cents) {
        return new LedgerEntry(orderId, cents, LedgerEntry.Status.DECLINED, "card issuer declined");
    }

    private static Order order(String orderId, String customerId, boolean finalSale) {
        return new Order(orderId, customerId, "Arc headphones", "HEADPHONES", 12000, 800,
                LocalDate.parse("2026-12-01"), finalSale, false, false, Order.OrderStatus.DELIVERED);
    }
}
