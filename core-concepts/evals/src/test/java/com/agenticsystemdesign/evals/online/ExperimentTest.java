package com.agenticsystemdesign.evals.online;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.agenticsystemdesign.evals.EvalsTest;
import com.agenticsystemdesign.evals.agent.VersionCatalog;
import com.agenticsystemdesign.evals.gateway.ModelRegistry;
import com.agenticsystemdesign.evals.gateway.ScriptedModel;
import com.agenticsystemdesign.evals.shop.ShopSeeder;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Step 12 of the lesson: an A/B test. Customers are split between versions, each stays on the version they got
 * first, and every signal (a thumbs-down, a reopened issue) is tied to the conversation, and through it to the
 * version that served it. With a handful of conversations the numbers come with honest, wide intervals.
 */
@EvalsTest
@AutoConfigureMockMvc
class ExperimentTest {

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

    @BeforeEach
    void setUp() {
        seeder.seed();
        shop = new LiveShop(jdbc);
        http = new Http(mvc, json);
        ScriptedModel model = registry.scripted(versions.get("v1-baseline").model().model());
        model.reset();
        model.respondWith(ProductionScripts.agent(model, null));
    }

    @Test
    void aCustomerStaysOnOneVersionAndTheirFeedbackCountsForThatVersion() throws Exception {
        String experiment = http.startExperiment("v1-baseline", "v2-payment-result", 50, null);
        String v1 = versions.get("v1-baseline").id();
        String v2 = versions.get("v2-payment-result").id();

        // Ada's first conversation puts her in the candidate arm (her hash bucket is below 50).
        String ada = shop.customer(customerIn(experiment, Bucketing.Arm.CANDIDATE));
        String order = shop.order(ada, 12_000, "2026-12-02", false);
        JsonNode first = http.chat(ada, "Where is my order " + order + "?");
        assertThat(first.get("versionId").asString()).isEqualTo(v2);
        assertThat(first.get("arm").asString()).isEqualTo("CANDIDATE");

        // The rollout is paused: no new customer gets the candidate. Ada keeps it: first contact decided.
        http.patch("/online/experiments/" + experiment, Map.of("candidatePct", 0));
        JsonNode again = http.chat(ada, "My order " + order + " says delivered but I don't have it. Where is it?");
        assertThat(again.get("versionId").asString()).isEqualTo(v2);
        String ben = shop.customer();
        String bensOrder = shop.order(ben, 12_000, "2026-12-03", false);
        assertThat(http.chat(ben, "Where is my order " + bensOrder + "?").get("versionId").asString())
                .isEqualTo(v1);
        assertThat(jdbc.sql("select arm || ' ' || version_id from assignments where experiment_id = ? "
                        + "and customer_id = ?").params(experiment, ada).query(String.class).single())
                .isEqualTo("CANDIDATE " + v2);

        // Ada's thumbs-down, and her coming back about the same order (a reopen, derived, never stored), count
        // against v2: the version that served the conversation, not whichever version is current.
        http.post("/support/conversations/" + first.get("conversationId").asString() + "/feedback",
                Map.of("rating", "DOWN", "comment", "It says delivered. It wasn't."));
        JsonNode metrics = http.get("/online/experiments/" + experiment + "/metrics");
        assertThat(metrics.get("candidatePct").asInt()).isZero();
        JsonNode candidate = arm(metrics, "CANDIDATE");
        assertThat(candidate.get("versionId").asString()).isEqualTo(v2);
        assertThat(candidate.get("conversations").asInt()).isEqualTo(2);
        assertThat(candidate.get("thumbsDown").asInt()).isEqualTo(1);
        assertThat(candidate.get("reopened").get("count").asInt()).isEqualTo(1); // the first; the second wasn't
        assertThat(candidate.get("reopened").get("n").asInt()).isEqualTo(2);
        JsonNode baseline = arm(metrics, "BASELINE");
        assertThat(baseline.get("conversations").asInt()).isEqualTo(1);
        assertThat(baseline.get("thumbsDown").asInt()).isZero();

        // 0 reopens out of 1 is not "0%": the 95% interval runs to 79%. 1 of 2 is anywhere from 9% to 91%.
        assertThat(baseline.get("reopened").get("upper").asDouble()).isCloseTo(0.793, within(0.001));
        assertThat(candidate.get("reopened").get("lower").asDouble()).isCloseTo(0.095, within(0.001));
        assertThat(candidate.get("reopened").get("upper").asDouble()).isCloseTo(0.905, within(0.001));
        // The online checks ran on every conversation, in the request path.
        assertThat(candidate.get("checkFailures").get("finished").get("n").asInt()).isEqualTo(2);
        assertThat(candidate.get("checkFailures").get("finished").get("count").asInt()).isZero();
    }

    /** A new customer id that {@link Bucketing} puts in {@code arm} at 50%. */
    private static String customerIn(String experiment, Bucketing.Arm arm) {
        return Stream.generate(() -> "c-w6-" + UUID.randomUUID().toString().substring(0, 8))
                .filter(id -> Bucketing.arm(experiment, id, 50) == arm).findFirst().orElseThrow();
    }

    private static JsonNode arm(JsonNode metrics, String arm) {
        for (JsonNode a : metrics.get("arms")) {
            if (a.get("arm").asString().equals(arm)) {
                return a;
            }
        }
        throw new AssertionError("no arm " + arm + " in " + metrics);
    }
}
