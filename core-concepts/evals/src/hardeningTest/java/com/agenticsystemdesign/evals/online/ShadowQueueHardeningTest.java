package com.agenticsystemdesign.evals.online;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.agenticsystemdesign.evals.EvalsTest;
import com.agenticsystemdesign.evals.agent.VersionCatalog;
import com.agenticsystemdesign.evals.gateway.ModelRegistry;
import com.agenticsystemdesign.evals.gateway.ScriptedModel;
import com.agenticsystemdesign.evals.shop.ShopSeeder;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

/** A full shadow queue drops the copy and counts it; the live replies are untouched. */
@EvalsTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "evals.online.shadow-queue=1")
class ShadowQueueHardeningTest {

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

    @Test
    void aFullShadowQueueDropsAndCountsTheCopyAndTheLiveReplyIsUnaffected() throws Exception {
        seeder.seed();
        LiveShop shop = new LiveShop(jdbc);
        Http http = new Http(mvc, json);
        ScriptedModel model = registry.scripted(versions.get("v1-baseline").model().model());
        model.reset();
        CountDownLatch gate = new CountDownLatch(1);
        model.respondWith(ProductionScripts.agent(model, gate));
        String experiment = http.startExperiment("v1-baseline", "v2-payment-result", 0, "v3-eager");

        // One copy runs (held at the gate), one waits in the queue of 1, the third finds it full.
        List<String> conversations = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            String customer = shop.customer();
            String order = shop.order(customer, 12_000, "2026-12-02", false);
            var reply = http.chat(customer, "Where is my order " + order + "?");
            assertThat(reply.get("reply").asString()).isEqualTo("Your order " + order + " is DELIVERED.");
            conversations.add(reply.get("conversationId").asString());
        }
        assertThat(http.get("/online/experiments/" + experiment + "/metrics").get("shadow").get("dropped").asLong())
                .isEqualTo(1);

        gate.countDown();
        await().atMost(Duration.ofSeconds(10)).until(() -> shadowRuns(conversations) == 2);
        assertThat(jdbc.sql("select count(*) from shadow_runs where conversation_id = ?")
                .param(conversations.getLast()).query(Integer.class).single()).isZero();
    }

    private int shadowRuns(List<String> conversations) {
        return jdbc.sql("select count(*) from shadow_runs where conversation_id in (?, ?, ?)")
                .params(conversations.toArray()).query(Integer.class).single();
    }
}
