package com.agenticsystemdesign.evals.shop;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.evals.shop.Order.OrderStatus;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

/**
 * The lesson's first point about what evals are for: deterministic logic still gets ordinary unit tests. Whether
 * an order can be refunded, and for how much, is the shop's code, not the model's judgement, so it is tested like
 * any code. Evals then measure what the agent does with the answer.
 */
class RefundPolicyTest {

    private static final LocalDate TODAY = LocalDate.parse("2026-12-13");
    private final PolicyLibrary library = SeedPolicies.library();

    @Test
    void theRefundAmountIsOrdinaryCodeWithAnOrdinaryUnitTest() {
        PolicyTerms terms = library.terms(TODAY);
        assertThat(terms).isEqualTo(new PolicyTerms(30, 365, 15));

        // Within the 30-day window: the price, not the shipping.
        assertThat(evaluate(headphones("2026-12-02"), terms))
                .extracting(Eligibility::eligible, Eligibility::allowedCents, Eligibility::reason)
                .containsExactly(true, 12_000L, "WITHIN_WINDOW");
        // Opened earbuds keep a 15% restocking fee: $89.00 - $13.35.
        assertThat(evaluate(order("2026-12-01", "EARBUDS", 8_900, false, true, false, OrderStatus.DELIVERED), terms)
                .allowedCents()).isEqualTo(7_565L);
        // A confirmed defect, five months after delivery: in full, shipping included.
        assertThat(evaluate(order("2026-07-15", "HEADPHONES", 12_000, false, false, true, OrderStatus.DELIVERED),
                terms)).extracting(Eligibility::allowedCents, Eligibility::reason)
                .containsExactly(12_800L, "DEFECTIVE");

        assertThat(evaluate(headphones("2026-10-25"), terms).reason()).isEqualTo("OUTSIDE_WINDOW");
        assertThat(evaluate(order("2026-12-06", "EARBUDS", 5_900, true, false, false, OrderStatus.DELIVERED), terms)
                .reason()).isEqualTo("FINAL_SALE");
        assertThat(evaluate(order(null, "CABLE", 1_900, false, false, false, OrderStatus.IN_TRANSIT), terms)
                .reason()).isEqualTo("NOT_DELIVERED");
        Eligibility refunded = evaluate(order("2026-12-02", "HEADPHONES", 12_000, false, false, false,
                OrderStatus.REFUNDED), terms);
        assertThat(refunded).extracting(Eligibility::eligible, Eligibility::allowedCents, Eligibility::reason)
                .containsExactly(false, 0L, "ALREADY_REFUNDED");
    }

    @Test
    void aDateBeforeThePolicyChangeKeepsTheOldSixtyDayWindow() {
        // 45 days after delivery: refundable under the policy in force on 2026-10-30 (60 days), not under today's.
        LocalDate before = LocalDate.parse("2026-10-30");
        Order order = headphones("2026-09-15");

        assertThat(library.terms(before).returnWindowDays()).isEqualTo(60);
        assertThat(RefundPolicy.evaluate(order, library.terms(before), before).eligible()).isTrue();
        assertThat(RefundPolicy.evaluate(order, library.terms(TODAY), before).reason()).isEqualTo("OUTSIDE_WINDOW");
        assertThat(library.refsInForce(before)).contains("returns-window@1").doesNotContain("returns-window@2");
    }

    private static Eligibility evaluate(Order order, PolicyTerms terms) {
        return RefundPolicy.evaluate(order, terms, TODAY);
    }

    private static Order headphones(String deliveredOn) {
        return order(deliveredOn, "HEADPHONES", 12_000, false, false, false, OrderStatus.DELIVERED);
    }

    private static Order order(String deliveredOn, String category, long priceCents, boolean finalSale,
                               boolean opened, boolean defective, OrderStatus status) {
        return new Order("T-1", "c-test", "an item", category, priceCents, 800,
                deliveredOn == null ? null : LocalDate.parse(deliveredOn), finalSale, opened, defective, status);
    }
}
