package com.agenticsystemdesign.evals.shop;

import com.agenticsystemdesign.evals.seed.Seeder;
import com.agenticsystemdesign.evals.seed.Yaml;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Loads the shop: every policy version ({@code seed/policies.yaml}) and the live customers and orders
 * ({@code seed/shop.yaml}). Idempotent: rows that exist are left alone, so a refunded order stays refunded.
 */
@Component
public class ShopSeeder implements Seeder {

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public ShopSeeder(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public int order() {
        return 10;
    }

    @Override
    public void seed() {
        for (PolicyDoc d : SeedPolicies.load()) {
            jdbc.sql("""
                            insert into policy_docs (doc_id, version, effective_from, effective_to, title, body, terms)
                            values (?, ?, ?, ?, ?, ?, cast(? as jsonb)) on conflict do nothing""")
                    .params(d.docId(), d.version(), d.effectiveFrom(), d.effectiveTo(), d.title(), d.body(),
                            json.writeValueAsString(d.terms()))
                    .update();
        }
        JsonNode shop = Yaml.read("seed/shop.yaml");
        for (JsonNode c : shop.get("customers")) {
            jdbc.sql("insert into customers (customer_id, name) values (?, ?) on conflict do nothing")
                    .params(c.get("customerId").asString(), c.get("name").asString()).update();
        }
        for (JsonNode node : shop.get("orders")) {
            Order o = Yaml.convert(node, Order.class);
            jdbc.sql("""
                            insert into orders (order_id, customer_id, item, category, price_cents,
                                                shipping_cents, delivered_on, final_sale, opened,
                                                defective_reported, status, card_closed)
                            values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) on conflict do nothing""")
                    .params(o.orderId(), o.customerId(), o.item(), o.category(), o.priceCents(), o.shippingCents(),
                            o.deliveredOn(), o.finalSale(), o.opened(), o.defectiveReported(), o.status().name(),
                            node.path("cardClosed").asBoolean(false))
                    .update();
        }
    }
}
