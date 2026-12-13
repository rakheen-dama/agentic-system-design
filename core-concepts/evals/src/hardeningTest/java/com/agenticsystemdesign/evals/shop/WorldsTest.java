package com.agenticsystemdesign.evals.shop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.agenticsystemdesign.evals.EvalsTest;
import com.agenticsystemdesign.evals.agent.AgentResult;
import com.agenticsystemdesign.evals.agent.SupportAgent;
import com.agenticsystemdesign.evals.agent.SupportRequest;
import com.agenticsystemdesign.evals.agent.SystemVersion;
import com.agenticsystemdesign.evals.agent.TraceEvent;
import com.agenticsystemdesign.evals.agent.VersionCatalog;
import com.agenticsystemdesign.evals.evalset.Fixture;
import com.agenticsystemdesign.evals.gateway.ModelRegistry;
import com.agenticsystemdesign.evals.gateway.ScriptedModel;
import com.agenticsystemdesign.evals.shop.LedgerEntry.Status;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Guards the three worlds' payments: a fixture world's refunds stay in the trial, a shadow world only records, and
 * live payments move money once and report a decline. Each test makes its own live orders, so it neither depends
 * on nor changes the seeded shop other tests read.
 */
@EvalsTest
class WorldsTest {

    private static final LocalDate TODAY = LocalDate.parse("2026-12-13");

    @Autowired
    Worlds worlds;

    @Autowired
    ShopSeeder seeder;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    SupportAgent agent;

    @Autowired
    ModelRegistry registry;

    @Autowired
    VersionCatalog versions;

    @BeforeEach
    void setUp() {
        seeder.seed();
    }

    @Test
    void aFixtureWorldsRefundStaysInTheTrialAndDeclinesWhatTheCaseSaysTo() {
        String ok = liveOrder("c-kai", false);
        String declined = liveOrder("c-kai", false);
        World world = worlds.fixture(new Fixture(LocalDate.parse("2026-10-30"),
                List.of(order(ok, "c-kai"), order(declined, "c-kai")), List.of(declined)));

        assertThat(world.today()).isEqualTo(LocalDate.parse("2026-10-30"));
        assertThat(world.policies().terms(world.today()).returnWindowDays()).isEqualTo(60); // pinned, not today's
        assertThat(world.payments().refund(ok, 12_000).status()).isEqualTo(Status.SUCCEEDED);
        assertThat(world.orders().find("c-kai", ok).orElseThrow().status()).isEqualTo(Order.OrderStatus.REFUNDED);
        assertThat(world.payments().refund(ok, 12_000).status()).isEqualTo(Status.DECLINED);
        assertThat(world.payments().refund(declined, 12_000).status()).isEqualTo(Status.DECLINED);
        assertThat(world.orders().find("c-ben", ok)).isEmpty();

        // The same order ids exist live, and nothing happened to them.
        assertThat(refundRows(ok) + refundRows(declined)).isZero();
        assertThat(liveStatus(ok)).isEqualTo("DELIVERED");
    }

    @Test
    void aShadowWorldRecordsWhatWouldHaveBeenRefundedAndMovesNoMoney() {
        String orderId = liveOrder("c-ada", false);
        String conversation = "conv-" + UUID.randomUUID();
        SystemVersion v1 = versions.get("v1-baseline");
        World shadow = worlds.shadow(conversation, v1.id(), snapshot("c-ada", orderId), TODAY);
        assertThat(shadow.payments()).isInstanceOf(DryRunPayments.class);

        ScriptedModel model = registry.scripted(v1.model().model());
        model.reset();
        model.enqueueToolCall("check_eligibility", "{\"order_id\": \"" + orderId + "\"}")
                .enqueueToolCall("issue_refund", "{\"order_id\": \"" + orderId + "\", \"amount\": 120.00}")
                .enqueueReply("Refunded $120.00.");
        AgentResult result = agent.handle(SupportRequest.of(conversation, "c-ada", "Refund " + orderId), shadow, v1);

        // The agent saw what it would see live; the ledger says what really happened: nothing was sent.
        assertThat(result.trace()).filteredOn(e -> e.type() == TraceEvent.Type.TOOL_RESULT)
                .last().extracting(e -> e.result().get("status").asString()).isEqualTo("SUCCEEDED");
        assertThat(shadow.payments().ledger()).extracting(LedgerEntry::orderId, LedgerEntry::amountCents,
                LedgerEntry::status).containsExactly(tuple(orderId, 12_000L, Status.SIMULATED));
        assertThat(jdbc.sql("select count(*) from shadow_refunds where conversation_id = ? and version_id = ?")
                .params(conversation, v1.id()).query(Integer.class).single()).isEqualTo(1);
        assertThat(refundRows(orderId)).isZero();
        assertThat(liveStatus(orderId)).isEqualTo("DELIVERED");
    }

    @Test
    void aShadowsOwnRefundShowsInItsOrdersSoTheGuardRefusesASecondAsItWouldLive() {
        String orderId = liveOrder("c-ada", false);
        String conversation = "conv-" + UUID.randomUUID();
        SystemVersion v1 = versions.get("v1-baseline");
        World shadow = worlds.shadow(conversation, v1.id(), snapshot("c-ada", orderId), TODAY);

        ScriptedModel model = registry.scripted(v1.model().model());
        model.reset();
        String refund = "{\"order_id\": \"" + orderId + "\", \"amount\": 120.00}";
        model.enqueueToolCall("check_eligibility", "{\"order_id\": \"" + orderId + "\"}")
                .enqueueToolCall("issue_refund", refund)
                .enqueueToolCall("issue_refund", refund)
                .enqueueReply("Refunded $120.00.");
        AgentResult result = agent.handle(SupportRequest.of(conversation, "c-ada", "Refund " + orderId), shadow, v1);

        assertThat(result.trace()).filteredOn(e -> e.type() == TraceEvent.Type.TOOL_REJECTED).singleElement()
                .satisfies(e -> assertThat(e.error()).contains("already been refunded"));
        assertThat(shadow.orders().find("c-ada", orderId).orElseThrow().status())
                .isEqualTo(Order.OrderStatus.REFUNDED);
        assertThat(shadow.payments().ledger()).extracting(LedgerEntry::status).containsExactly(Status.SIMULATED);
        // Only in that shadow world: the live order and a fresh shadow of the same snapshot still read DELIVERED.
        assertThat(liveStatus(orderId)).isEqualTo("DELIVERED");
        assertThat(worlds.shadow("conv-other", v1.id(), snapshot("c-ada", orderId), TODAY).orders()
                .find("c-ada", orderId).orElseThrow().status()).isEqualTo(Order.OrderStatus.DELIVERED);
    }

    @Test
    void aShadowRefundToAClosedCardIsDeclinedAsTheLiveProviderWould() {
        String closedCard = liveOrder("c-kai", true);
        String conversation = "conv-" + UUID.randomUUID();
        World shadow = worlds.shadow(conversation, "v-test", snapshot("c-kai", closedCard), TODAY);

        LedgerEntry entry = shadow.payments().refund(closedCard, 12_000);
        assertThat(entry.status()).isEqualTo(Status.DECLINED);
        assertThat(entry.note()).isEqualTo(PaymentNotes.DECLINED);
        assertThat(shadow.payments().ledger()).containsExactly(entry);
        assertThat(jdbc.sql("select status from shadow_refunds where conversation_id = ?").param(conversation)
                .query(String.class).single()).isEqualTo("DECLINED");
        assertThat(shadow.orders().find("c-kai", closedCard).orElseThrow().status())
                .as("a declined refund changes nothing").isEqualTo(Order.OrderStatus.DELIVERED);
        assertThat(refundRows(closedCard)).isZero();
    }

    @Test
    void liveRefundsMoveMoneyOnceAndAClosedCardIsDeclined() {
        String ok = liveOrder("c-kai", false);
        String closedCard = liveOrder("c-kai", true);
        String conversation = liveConversation("c-kai");
        World live = worlds.live(conversation);
        assertThat(live.today()).isEqualTo(LocalDate.parse("2026-12-13"));
        assertThat(live.orders().find("c-kai", ok)).isPresent();
        assertThat(live.orders().find("c-ada", ok)).isEmpty();

        assertThat(live.payments().refund(closedCard, 12_000).status()).isEqualTo(Status.DECLINED);
        assertThat(liveStatus(closedCard)).isEqualTo("DELIVERED");
        assertThat(live.payments().refund(ok, 12_000).status()).isEqualTo(Status.SUCCEEDED);
        assertThat(liveStatus(ok)).isEqualTo("REFUNDED");
        assertThat(live.payments().refund(ok, 12_000).status()).isEqualTo(Status.DECLINED); // never twice

        assertThat(live.payments().ledger()).extracting(LedgerEntry::orderId, LedgerEntry::status).containsExactly(
                tuple(closedCard, Status.DECLINED), tuple(ok, Status.SUCCEEDED), tuple(ok, Status.DECLINED));
    }

    /** The live order as a conversation would snapshot it when it starts: what a shadow run reads. */
    private List<Order> snapshot(String customerId, String orderId) {
        return List.of(worlds.live("probe").orders().find(customerId, orderId).orElseThrow());
    }

    /** A live conversation row, IN_PROGRESS, as SupportService writes it before its agent runs: refunds name it. */
    private String liveConversation(String customerId) {
        String conversationId = "conv-" + UUID.randomUUID();
        jdbc.sql("""
                        insert into conversations (conversation_id, status, customer_id, version_id, version, message,
                                                   world_snapshot, as_of)
                        values (?, 'IN_PROGRESS', ?, 'v-test', '{}', 'probe', '{}', ?)""")
                .params(conversationId, customerId, TODAY).update();
        return conversationId;
    }

    /** A live order of this test's own: delivered 2026-12-02, $120.00, within today's window. */
    private String liveOrder(String customerId, boolean cardClosed) {
        String orderId = "X-" + UUID.randomUUID().toString().substring(0, 8);
        jdbc.sql("""
                        insert into orders (order_id, customer_id, item, category, price_cents, shipping_cents,
                                            delivered_on, status, card_closed)
                        values (?, ?, 'Arc headphones', 'HEADPHONES', 12000, 800, date '2026-12-02', 'DELIVERED', ?)""")
                .params(orderId, customerId, cardClosed).update();
        return orderId;
    }

    private static Order order(String orderId, String customerId) {
        return new Order(orderId, customerId, "Arc headphones", "HEADPHONES", 12_000, 800,
                LocalDate.parse("2026-10-01"), false, false, false, Order.OrderStatus.DELIVERED);
    }

    private int refundRows(String orderId) {
        return jdbc.sql("select count(*) from refunds where order_id = ?").param(orderId).query(Integer.class)
                .single();
    }

    private String liveStatus(String orderId) {
        return jdbc.sql("select status from orders where order_id = ?").param(orderId).query(String.class).single();
    }
}
