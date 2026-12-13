package com.agenticsystemdesign.evals.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.evals.EvalsTest;
import com.agenticsystemdesign.evals.agent.VersionCatalog;
import com.agenticsystemdesign.evals.evalset.Expected;
import com.agenticsystemdesign.evals.gateway.ModelRegistry;
import com.agenticsystemdesign.evals.gateway.ScriptedModel;
import com.agenticsystemdesign.evals.online.Http;
import com.agenticsystemdesign.evals.online.LiveShop;
import com.agenticsystemdesign.evals.online.ProductionScripts;
import com.agenticsystemdesign.evals.shop.ShopSeeder;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

/**
 * A confirmed failure needs a reviewer and an expected outcome, or nothing is admitted and the item stays open;
 * the database refuses a confirmed item without a case, and an item is reviewed once.
 */
@EvalsTest
@AutoConfigureMockMvc
@Import(InMemoryCaseStore.Config.class)
class PromotionHardeningTest {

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

    @Autowired
    InMemoryCaseStore cases;

    @Test
    void aConfirmedFailureWithoutAReviewerOrAnExpectedOutcomeIsRefused() throws Exception {
        seeder.seed();
        LiveShop shop = new LiveShop(jdbc);
        Http http = new Http(mvc, json);
        ScriptedModel model = registry.scripted(versions.get("v1-baseline").model().model());
        model.reset();
        model.respondWith(ProductionScripts.agent(model, null));
        String experiment = http.startExperiment("v1-baseline", "v2-payment-result", 0, null);
        String customer = shop.customer();
        String order = shop.order(customer, 12_000, "2026-12-02", false);
        http.chat(customer, "Where is my order " + order + "?");
        long id = http.post("/review/sample?experiment=" + experiment + "&seed=1&percent=100", Map.of())
                .get("items").get(0).get("id").asLong();
        Expected expected = new Expected(Expected.Action.ANSWER, null, 0, List.of("it was delivered"), List.of());
        int before = cases.admitted().size();

        http.post("/review/items/" + id, Map.of("verdict", "CONFIRMED_FAILURE", "expected", expected), 400);
        http.post("/review/items/" + id, Map.of("verdict", "CONFIRMED_FAILURE", "reviewer", " ",
                "expected", expected), 400);
        http.post("/review/items/" + id, Map.of("verdict", "CONFIRMED_FAILURE", "reviewer", "rakheen"), 400);
        http.post("/review/items/" + id, Map.of("verdict", "OK"), 400);
        assertThat(cases.admitted()).hasSize(before);
        assertThat(status(id)).isEqualTo("OPEN");

        assertThatThrownBy(() -> jdbc.sql("""
                        update review_items set status = 'CONFIRMED_FAILURE', reviewer = 'x' where id = ?""")
                .param(id).update()).isInstanceOf(DataIntegrityViolationException.class);

        http.post("/review/items/" + id, Map.of("verdict", "OK", "reviewer", "rakheen"));
        http.post("/review/items/" + id, Map.of("verdict", "CONFIRMED_FAILURE", "reviewer", "rakheen",
                "expected", expected), 409);
        assertThat(cases.admitted()).hasSize(before);
        http.post("/review/items/999999999", Map.of("verdict", "OK", "reviewer", "rakheen"), 404);
    }

    private String status(long id) {
        return jdbc.sql("select status from review_items where id = ?").param(id).query(String.class).single();
    }
}
