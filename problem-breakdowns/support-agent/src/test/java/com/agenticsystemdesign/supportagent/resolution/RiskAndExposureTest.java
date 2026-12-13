package com.agenticsystemdesign.supportagent.resolution;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Component 9, "match safeguards to risk": a refund above what the agent may refund alone, or one more after two in 30
 * days, waits for a rep; and the account's monthly exposure is reserved with a conditional UPDATE on a row keyed by
 * customer and month. All three limits live on the account, not the chat: a new case starts from the same count and
 * the same ledger.
 */
class RiskAndExposureTest extends ResolutionTestSupport {

    @Test
    void aHighValueOrRepeatedRefundWaitsForARepAndANewChatDoesNotResetTheLimit() {
        TestCustomer dana = newCustomer();

        // High value: the $649 espresso machine is eligible, but HIGH risk, so the confirmation holds it for a rep.
        String firstChat = openCase(dana);
        ActionView espresso = check(firstChat, dana, dana.order("O-1003"), dana.item("I-1003-1"),
                Reason.DAMAGED_ON_ARRIVAL);
        assertThat(espresso.decision()).isEqualTo(Decision.ELIGIBLE);
        assertThat(espresso.policyId()).isEqualTo("heavy-item-damage");
        assertThat(espresso.risk()).isEqualTo(Risk.HIGH);
        assertThat(espresso.riskReasons()).contains("$649.00 is above the $100.00");
        ActionView held = issuedAndConfirmed(firstChat, dana, espresso);
        assertThat(held.status()).isEqualTo(ActionStatus.AWAITING_REP_APPROVAL);
        assertThat(commerceRefunds(dana.item("I-1003-1")).count()).isZero();

        // The rep approves: SUBMITTING, then refunded. A person decided, so the monthly ledger isn't touched.
        ActionView approved = resolution.repDecide(firstChat, "rep-sam", held.actionId(), true, "photos checked");
        assertThat(approved.status()).isEqualTo(ActionStatus.SUBMITTING);
        assertThat(resolution.submit(held.actionId()).status()).isEqualTo(ActionStatus.SUCCEEDED);
        assertThat(exposureUsed(dana)).isEqualByComparingTo("0");

        // A new chat: the coffee maker is the second refund in 30 days, still LOW. It reserves $49.99 of the month.
        String secondChat = openCase(dana);
        ActionView coffee = checkedIssuedAndConfirmed(secondChat, dana, dana.order("O-1001"), dana.item("I-1001-1"),
                Reason.DAMAGED_ON_ARRIVAL);
        assertThat(coffee.status()).isEqualTo(ActionStatus.SUBMITTING);
        assertThat(resolution.submit(coffee.actionId()).status()).isEqualTo(ActionStatus.SUCCEEDED);
        assertThat(exposureUsed(dana)).isEqualByComparingTo("49.99");

        // Another new chat: a $20 item, small, but the third refund in 30 days. The count came along: a rep approves.
        String thirdChat = openCase(dana);
        String[] cheap = smallDeliveredYesterday(dana, "20.00");
        ActionView third = check(thirdChat, dana, cheap[0], cheap[1], Reason.DAMAGED_ON_ARRIVAL);
        assertThat(third.risk()).isEqualTo(Risk.HIGH);
        assertThat(third.riskReasons()).contains("2 refunds in the last 30 days");
        ActionView thirdConfirmed = issuedAndConfirmed(thirdChat, dana, third);
        assertThat(thirdConfirmed.status()).isEqualTo(ActionStatus.AWAITING_REP_APPROVAL);

        // The monthly ledger. With the defaults (at most $100 per LOW refund, a rep from the third) the count trips
        // before $250 is spent, so this customer's account has a $60 month to show the ledger on its own.
        TestCustomer pat = newCustomer();
        jdbc.sql("insert into refund_exposure (customer_id, period, limit_usd) values (:c, :p, 60.00)")
                .param("c", pat.id()).param("p", thisMonth()).update();
        String patFirstChat = openCase(pat);
        ActionView patCoffee = checkedIssuedAndConfirmed(patFirstChat, pat, pat.order("O-1001"), pat.item("I-1001-1"),
                Reason.DAMAGED_ON_ARRIVAL);
        assertThat(patCoffee.status()).isEqualTo(ActionStatus.SUBMITTING);
        assertThat(exposureUsed(pat)).isEqualByComparingTo("49.99");

        // A new chat, a LOW refund ($20, the second in 30 days): $69.99 doesn't fit the $60 month, so a rep approves.
        String patSecondChat = openCase(pat);
        String[] patCheap = smallDeliveredYesterday(pat, "20.00");
        ActionView patSecond = check(patSecondChat, pat, patCheap[0], patCheap[1], Reason.DAMAGED_ON_ARRIVAL);
        assertThat(patSecond.risk()).isEqualTo(Risk.LOW);
        ActionView heldByLedger = issuedAndConfirmed(patSecondChat, pat, patSecond);
        assertThat(heldByLedger.status()).isEqualTo(ActionStatus.AWAITING_REP_APPROVAL);
        assertThat(heldByLedger.riskReasons()).contains("monthly limit of $60.00");
        assertThat(exposureUsed(pat)).isEqualByComparingTo("49.99");
    }

    /** One more order for the customer: a small appliance placed 3 days ago, delivered yesterday. {order, item}. */
    private String[] smallDeliveredYesterday(TestCustomer customer, String paid) {
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        String order = "O-X-" + suffix;
        String item = "I-X-" + suffix;
        Instant now = Instant.now();
        jdbc.sql("""
                        insert into commerce.orders (order_id, customer_id, region, placed_at, delivered_at)
                        values (:o, :c, 'US', :placed, :delivered)""")
                .param("o", order).param("c", customer.id())
                .param("placed", Timestamp.from(now.minus(Duration.ofDays(3))))
                .param("delivered", Timestamp.from(now.minus(Duration.ofDays(1)))).update();
        jdbc.sql("""
                        insert into commerce.order_lines (order_id, item_id, sku, name, category, listing_description,
                                                          list_price_usd, paid_usd)
                        values (:o, :i, 'MILK-F', 'Milk frother', 'small-appliance', 'Handheld milk frother.',
                                :paid, :paid)""")
                .param("o", order).param("i", item).param("paid", new BigDecimal(paid)).update();
        return new String[] {order, item};
    }

    private BigDecimal exposureUsed(TestCustomer customer) {
        return jdbc.sql("select used_usd from refund_exposure where customer_id = :c and period = :p")
                .param("c", customer.id()).param("p", thisMonth()).query(BigDecimal.class).optional()
                .orElse(BigDecimal.ZERO);
    }

    private static String thisMonth() {
        return YearMonth.now(ZoneOffset.UTC).toString();
    }
}
