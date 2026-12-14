package com.agenticsystemdesign.supportagent.world;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * Larkfield Home's world: the policies (world/policies.yaml) and a customer's orders (world/larkfield.yaml), with
 * every date relative to today, so the demo and the tests read the same story whenever they run.
 *
 * <p>{@link #installCustomer} installs the orders for any customer id with a suffix on every order and item id, so a
 * test or an eval scenario gets an untouched copy of the world (the lesson's "reset order state for each run").
 */
@Component
public class World {

    public static final String DANA = "cust-dana";

    private static final YAMLMapper YAML = YAMLMapper.builder()
            .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE).build();

    private final JdbcClient jdbc;
    private final Clock clock;

    World(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    // ── The YAML shapes ─────────────────────────────────────────────────────────────────────────────────────────

    record PolicyFile(List<PolicyDoc> policies) { }

    record PolicyDoc(String id, String title, String author, List<String> categories, List<String> regions,
                     String promoCode, int effectiveFrom, Integer effectiveTo, JsonNode rule, String body) { }

    record OrderFile(List<OrderDoc> orders, List<HistoryDoc> history) { }

    record OrderDoc(String id, int placed, Integer delivered, String promo, List<LineDoc> lines,
                    List<CarrierDoc> carrier) { }

    record LineDoc(String item, String sku, String name, String category, String listing, BigDecimal listPrice,
                   BigDecimal paid) { }

    record CarrierDoc(int day, String code, String note) { }

    record HistoryDoc(String caseSuffix, int day, String order, String item, String reason, String decision,
                      String detail, String policy, int policyVersion) { }

    // ── Seeding ─────────────────────────────────────────────────────────────────────────────────────────────────

    /** Publishes the policy file if the store is empty (versions in file order per policy id). */
    @Transactional
    public void seedPolicies() {
        if (jdbc.sql("select count(*) from policies").query(Long.class).single() > 0) {
            return;
        }
        LocalDate today = today();
        java.util.Map<String, Integer> versions = new java.util.HashMap<>();
        for (PolicyDoc p : read("world/policies.yaml", PolicyFile.class).policies()) {
            int version = versions.merge(p.id(), 1, Integer::sum);
            jdbc.sql("""
                            insert into policies (policy_id, version, title, body, categories, regions, promo_code,
                                                  effective_from, effective_to, rule, author, published_at)
                            values (:id, :v, :title, :body, :categories, :regions, :promo, :from, :to,
                                    cast(:rule as jsonb), :author, :published)""")
                    .param("id", p.id()).param("v", version).param("title", p.title()).param("body", p.body())
                    .param("categories", p.categories().toArray(String[]::new))
                    .param("regions", p.regions().toArray(String[]::new))
                    .param("promo", p.promoCode())
                    .param("from", today.plusDays(p.effectiveFrom()))
                    .param("to", p.effectiveTo() == null ? null : today.plusDays(p.effectiveTo()))
                    .param("rule", p.rule() == null ? null : p.rule().toString())
                    .param("author", p.author())
                    .param("published", Timestamp.from(day(Math.min(0, p.effectiveFrom()))))
                    .update();
        }
    }

    /** Dana, with her orders and her past case, if she isn't there yet (the demo's customer). */
    @Transactional
    public void seedDana() {
        if (jdbc.sql("select count(*) from commerce.customers where customer_id = :c").param("c", DANA)
                .query(Long.class).single() == 0) {
            installCustomer(DANA, "Dana", "US", "", true);
        }
    }

    /**
     * Installs the world's orders for {@code customerId}. With a non-empty {@code suffix}, every order and item id gets
     * {@code -<suffix>} (O-1001-ab12), so copies never collide.
     *
     * @param withHistory also the closed past case (the preloaded support history)
     */
    @Transactional
    public void installCustomer(String customerId, String name, String region, String suffix, boolean withHistory) {
        OrderFile file = read("world/larkfield.yaml", OrderFile.class);
        jdbc.sql("insert into commerce.customers (customer_id, name, region) values (:c, :n, :r)")
                .param("c", customerId).param("n", name).param("r", region).update();
        for (OrderDoc o : file.orders()) {
            jdbc.sql("""
                            insert into commerce.orders (order_id, customer_id, region, placed_at, delivered_at, promo_code)
                            values (:o, :c, :r, :placed, :delivered, :promo)""")
                    .param("o", id(o.id(), suffix)).param("c", customerId).param("r", region)
                    .param("placed", Timestamp.from(day(o.placed())))
                    .param("delivered", o.delivered() == null ? null : Timestamp.from(day(o.delivered())))
                    .param("promo", o.promo()).update();
            for (LineDoc l : o.lines()) {
                jdbc.sql("""
                                insert into commerce.order_lines (order_id, item_id, sku, name, category,
                                    listing_description, list_price_usd, paid_usd)
                                values (:o, :i, :sku, :name, :cat, :listing, :list, :paid)""")
                        .param("o", id(o.id(), suffix)).param("i", id(l.item(), suffix)).param("sku", l.sku())
                        .param("name", l.name()).param("cat", l.category()).param("listing", l.listing())
                        .param("list", l.listPrice()).param("paid", l.paid()).update();
            }
            for (CarrierDoc c : o.carrier() == null ? List.<CarrierDoc>of() : o.carrier()) {
                jdbc.sql("insert into commerce.carrier_events (order_id, at, code, note) values (:o, :at, :code, :note)")
                        .param("o", id(o.id(), suffix)).param("at", Timestamp.from(day(c.day()).plusSeconds(3600)))
                        .param("code", c.code()).param("note", c.note()).update();
            }
        }
        if (withHistory) {
            for (HistoryDoc h : file.history()) {
                installPastCase(customerId, suffix, h);
            }
        }
    }

    private void installPastCase(String customerId, String suffix, HistoryDoc h) {
        String caseId = "C-" + h.caseSuffix() + (suffix.isEmpty() ? "" : "-" + suffix);
        Timestamp at = Timestamp.from(day(h.day()));
        jdbc.sql("""
                        insert into cases (case_id, customer_id, first_client_message_id, status, created_at)
                        values (:id, :c, 'seed', 'CLOSED', :at)""")
                .param("id", caseId).param("c", customerId).param("at", at).update();
        jdbc.sql("""
                        insert into actions (action_id, case_id, customer_id, order_id, item_id, reason, decision,
                            decision_detail, policy_id, policy_version, status, expires_at, created_at, updated_at)
                        values (:a, :case, :c, :o, :i, :reason, :decision, :detail, :policy, :pv, :decision,
                                :expires, :at, :at)""")
                .param("a", "A-" + h.caseSuffix() + (suffix.isEmpty() ? "" : "-" + suffix)).param("case", caseId)
                .param("c", customerId).param("o", id(h.order(), suffix)).param("i", id(h.item(), suffix))
                .param("reason", h.reason()).param("decision", h.decision()).param("detail", h.detail())
                .param("policy", h.policy()).param("pv", h.policyVersion())
                .param("expires", Timestamp.from(day(h.day()).plusSeconds(86_400))).param("at", at)
                .update();
    }

    /** {@code O-1001} with suffix {@code ab12} is {@code O-1001-ab12}; no suffix, unchanged. */
    public static String id(String base, String suffix) {
        return suffix == null || suffix.isEmpty() ? base : base + "-" + suffix;
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(ZoneOffset.UTC));
    }

    /** 10:00 UTC on today + offset days. */
    private Instant day(int offset) {
        return today().plusDays(offset).atTime(10, 0).toInstant(ZoneOffset.UTC);
    }

    private static <T> T read(String path, Class<T> type) {
        try (InputStream in = new ClassPathResource(path).getInputStream()) {
            return YAML.readValue(in, type);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
