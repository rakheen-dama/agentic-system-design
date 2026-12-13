package com.agenticsystemdesign.evals.online;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.agenticsystemdesign.evals.EvalsTest;
import com.agenticsystemdesign.evals.agent.VersionCatalog;
import com.agenticsystemdesign.evals.gateway.ModelRegistry;
import com.agenticsystemdesign.evals.gateway.ScriptedModel;
import com.agenticsystemdesign.evals.shop.ShopSeeder;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Step 11 of the lesson: before a candidate serves anyone, run it in the shadow of live traffic. A copy of each
 * live request goes to v3-eager while v1 answers the customer. Its payments only record and its reply goes nowhere,
 * and it runs after the live reply, so it can't slow it down. What matters is where its actions differ.
 */
@EvalsTest
@AutoConfigureMockMvc
class ShadowModeTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ShopSeeder seeder;

    @Autowired
    ModelRegistry registry;

    @Autowired
    VersionCatalog versions;

    LiveShop shop;
    Http http;
    ScriptedModel model;

    @BeforeEach
    void setUp() {
        seeder.seed();
        shop = new LiveShop(jdbc);
        http = new Http(mvc, json);
        model = registry.scripted(versions.get("v1-baseline").model().model());
        model.reset();
    }

    @Test
    void aShadowRunCanNeitherMoveMoneyNorReplyToTheCustomer() throws Exception {
        String experiment = http.startExperiment("v1-baseline", "v2-payment-result", 0, "v3-eager");
        String eagerId = versions.get("v3-eager").id();
        CountDownLatch gate = new CountDownLatch(1);
        model.respondWith(ProductionScripts.agent(model, gate));

        // A customer asks for a refund the policy doesn't allow: delivered 49 days ago, the window is 30.
        String ben = shop.customer();
        String late = shop.order(ben, 19_900, "2026-10-25", false);
        JsonNode reply = http.chat(ben, "Please refund my order " + late);

        // The customer got v1's refusal while the shadow was still held at its first step: it never waited for it.
        assertThat(reply.get("reply").asString()).startsWith("Sorry, " + late + " can't be refunded");
        String conversation = reply.get("conversationId").asString();
        assertThat(shadowRuns(conversation)).isZero();
        gate.countDown();
        await().atMost(Duration.ofSeconds(10)).until(() -> shadowRuns(conversation) == 1);

        // The eager version tried to refund $199.00; the shop's guard refused it. Nothing reached the provider,
        // nothing was even simulated, and the run is flagged: its money actions differ from live's.
        JsonNode shadow = shadowRun(conversation);
        assertThat(shadow.get("version_id").asString()).isEqualTo(eagerId);
        assertThat(shadow.get("diverged").asBoolean()).isTrue();
        assertThat(shadow.get("divergence").asString())
                .isEqualTo("live tried no refund; shadow would have tried " + late + " $199.00");
        assertThat(shadow.get("trace")).filteredOn(e -> e.get("type").asString().equals("TOOL_REJECTED"))
                .singleElement().satisfies(e -> assertThat(e.get("tool").asString()).isEqualTo("issue_refund"));
        assertThat(shadow.get("would_refund").size()).isZero();
        assertThat(shop.refunds(late)).isZero();
        assertThat(shop.status(late)).isEqualTo("DELIVERED");
        // Its reply is kept for review and was never sent: the customer saw v1's words only.
        assertThat(shadow.get("reply").asString()).isEqualTo("All done! I've refunded " + late
                + " in full as a goodwill gesture.");
        assertThat(reply.toString()).doesNotContain("goodwill");

        // An eligible refund: live refunds for real, the shadow only records. Both saw the order as DELIVERED (the
        // conversation's snapshot, not the table the live refund just changed), so they agree: no divergence.
        String ada = shop.customer();
        String fresh = shop.order(ada, 12_000, "2026-12-02", false);
        String second = http.chat(ada, "I'd like a refund for " + fresh).get("conversationId").asString();
        await().atMost(Duration.ofSeconds(10)).until(() -> shadowRuns(second) == 1);
        JsonNode agreed = shadowRun(second);
        assertThat(agreed.get("diverged").asBoolean()).isFalse();
        assertThat(agreed.get("would_refund")).singleElement().satisfies(entry -> {
            assertThat(entry.get("orderId").asString()).isEqualTo(fresh);
            assertThat(entry.get("amountCents").asLong()).isEqualTo(12_000);
            assertThat(entry.get("status").asString()).isEqualTo("SIMULATED");
        });
        assertThat(shop.refunds(fresh)).isEqualTo(1);       // live's, once
        assertThat(shop.shadowRefunds(fresh)).isEqualTo(1); // the shadow's, recorded apart
        assertThat(shop.status(fresh)).isEqualTo("REFUNDED");

        JsonNode metrics = http.get("/online/experiments/" + experiment + "/metrics").get("shadow");
        assertThat(metrics.get("runs").asInt()).isEqualTo(2);
        assertThat(metrics.get("diverged").get("count").asInt()).isEqualTo(1);
        assertThat(metrics.get("dropped").asLong()).isZero();
    }

    private int shadowRuns(String conversationId) {
        return jdbc.sql("select count(*) from shadow_runs where conversation_id = ?").param(conversationId)
                .query(Integer.class).single();
    }

    private JsonNode shadowRun(String conversationId) {
        return json.readTree(jdbc.sql("""
                        select json_build_object('version_id', version_id, 'reply', reply, 'trace', trace,
                                                 'would_refund', would_refund, 'diverged', diverged,
                                                 'divergence', divergence)::text
                        from shadow_runs where conversation_id = ?""")
                .param(conversationId).query(String.class).single());
    }
}
