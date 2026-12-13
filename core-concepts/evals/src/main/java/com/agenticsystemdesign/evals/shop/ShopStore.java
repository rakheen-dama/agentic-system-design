package com.agenticsystemdesign.evals.shop;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * The shop's database, read side: every policy version ever written (the {@link PolicyLibrary} eval trials read
 * their pinned policies from) and the customers' orders. Besides reads, it writes one table, {@code shadow_refunds}.
 * It never writes the live ledger: only {@link LiveWorld}'s own payments can do that, so nothing that holds a
 * ShopStore (a shadow world, say) can move money.
 */
@Component
public class ShopStore implements PolicyLibrary, World.Orders {

    private static final TypeReference<Map<String, Integer>> TERMS = new TypeReference<>() { };
    private static final String ORDER_COLUMNS = """
            order_id, customer_id, item, category, price_cents, shipping_cents, delivered_on, final_sale, opened,
            defective_reported, status""";

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public ShopStore(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public List<PolicyDoc> all() {
        return jdbc.sql("""
                        select doc_id, version, effective_from, effective_to, title, body, terms::text as terms
                        from policy_docs order by doc_id, version""")
                .query((rs, n) -> new PolicyDoc(rs.getString("doc_id"), rs.getInt("version"),
                        rs.getObject("effective_from", LocalDate.class), rs.getObject("effective_to", LocalDate.class),
                        rs.getString("title"), rs.getString("body"), json.readValue(rs.getString("terms"), TERMS)))
                .list();
    }

    /** Only the customer's own orders: another customer's order id is simply not found. */
    @Override
    public Optional<Order> find(String customerId, String orderId) {
        return jdbc.sql("select " + ORDER_COLUMNS + " from orders where customer_id = ? and order_id = ?")
                .params(customerId, orderId).query(ShopStore::order).optional();
    }

    @Override
    public List<Order> list(String customerId) {
        return jdbc.sql("select " + ORDER_COLUMNS + " from orders where customer_id = ? order by order_id")
                .param(customerId).query(ShopStore::order).list();
    }

    public Optional<String> customerName(String customerId) {
        return jdbc.sql("select name from customers where customer_id = ?").param(customerId)
                .query(String.class).optional();
    }

    /** Whether the live payment provider would decline a refund to this order's card (a read, never a write). */
    boolean cardClosed(String orderId) {
        return jdbc.sql("select card_closed from orders where order_id = ?").param(orderId)
                .query(Boolean.class).optional().orElse(false);
    }

    /** A shadow run's "would have refunded" (SIMULATED or DECLINED): written here, never sent anywhere. */
    void recordShadowRefund(String conversationId, String versionId, LedgerEntry entry) {
        jdbc.sql("""
                        insert into shadow_refunds (conversation_id, version_id, order_id, amount_cents, status)
                        values (?, ?, ?, ?, ?)""")
                .params(conversationId, versionId, entry.orderId(), entry.amountCents(), entry.status().name())
                .update();
    }

    List<LedgerEntry> shadowLedger(String conversationId, String versionId) {
        return jdbc.sql("""
                        select order_id, amount_cents, status from shadow_refunds
                        where conversation_id = ? and version_id = ? order by id""")
                .params(conversationId, versionId)
                .query(ShopStore::ledgerEntry).list();
    }

    /** A row of refunds or shadow_refunds, with the note every world gives that status. */
    static LedgerEntry ledgerEntry(ResultSet rs, int rowNum) throws SQLException {
        LedgerEntry.Status status = LedgerEntry.Status.valueOf(rs.getString("status"));
        return new LedgerEntry(rs.getString("order_id"), rs.getLong("amount_cents"), status, PaymentNotes.of(status));
    }

    static Order order(ResultSet rs, int rowNum) throws SQLException {
        return new Order(rs.getString("order_id"), rs.getString("customer_id"), rs.getString("item"),
                rs.getString("category"), rs.getLong("price_cents"), rs.getLong("shipping_cents"),
                rs.getObject("delivered_on", LocalDate.class), rs.getBoolean("final_sale"), rs.getBoolean("opened"),
                rs.getBoolean("defective_reported"), Order.OrderStatus.valueOf(rs.getString("status")));
    }
}
