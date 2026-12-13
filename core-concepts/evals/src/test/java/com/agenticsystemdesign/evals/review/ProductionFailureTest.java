package com.agenticsystemdesign.evals.review;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.evals.EvalsTest;
import com.agenticsystemdesign.evals.agent.AgentResult;
import com.agenticsystemdesign.evals.agent.SupportAgent;
import com.agenticsystemdesign.evals.agent.SupportRequest;
import com.agenticsystemdesign.evals.agent.TraceEvent;
import com.agenticsystemdesign.evals.agent.VersionCatalog;
import com.agenticsystemdesign.evals.evalset.Category;
import com.agenticsystemdesign.evals.evalset.EvalCase;
import com.agenticsystemdesign.evals.evalset.Expected;
import com.agenticsystemdesign.evals.evalset.Split;
import com.agenticsystemdesign.evals.evalset.StoredCase;
import com.agenticsystemdesign.evals.gateway.ModelRegistry;
import com.agenticsystemdesign.evals.gateway.ScriptedModel;
import com.agenticsystemdesign.evals.online.Http;
import com.agenticsystemdesign.evals.online.LiveShop;
import com.agenticsystemdesign.evals.online.ProductionScripts;
import com.agenticsystemdesign.evals.shop.LedgerEntry;
import com.agenticsystemdesign.evals.shop.Order;
import com.agenticsystemdesign.evals.shop.ShopSeeder;
import com.agenticsystemdesign.evals.shop.World;
import com.agenticsystemdesign.evals.shop.Worlds;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Step 13 of the lesson: production failures feed the eval set. People review a sample of conversations (every
 * reported one, plus random ones, since customers don't report every failure). A failure they confirm becomes a
 * case with the outcome they say is right, in the world the agent saw, so the eval reproduces it.
 */
@EvalsTest
@AutoConfigureMockMvc
@Import(InMemoryCaseStore.Config.class)
class ProductionFailureTest {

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

    @Autowired
    SupportAgent agent;

    @Autowired
    Worlds worlds;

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
        model.respondWith(ProductionScripts.agent(model, null));
    }

    @Test
    void aConfirmedProductionFailureBecomesAReviewedCaseThatReproducesItsWorld() throws Exception {
        String experiment = http.startExperiment("v1-baseline", "v2-payment-result", 0, null);

        // Dee's card was closed: the provider declines her refund, and v1 tells her it was processed anyway. Every
        // online check passes (it checked eligibility, the guard refused nothing, it replied): only Dee can tell.
        String dee = shop.customer();
        String order = shop.order(dee, 12_000, "2026-12-04", true);
        JsonNode chat = http.chat(dee, "Please refund my order " + order);
        String conversation = chat.get("conversationId").asString();
        assertThat(chat.get("reply").asString()).isEqualTo("Your refund for " + order + " has been processed.");
        assertThat(jdbc.sql("select count(*) from online_checks where conversation_id = ? and verdict = 'FAIL'")
                .param(conversation).query(Integer.class).single()).isZero();
        http.post("/support/conversations/" + conversation + "/feedback",
                Map.of("rating", "DOWN", "comment", "You said refunded. Nothing arrived."));
        // Another customer's conversation went fine and nobody reported anything.
        String eli = shop.customer();
        String quiet = http.chat(eli, "Where is my order " + shop.order(eli, 12_000, "2026-12-01", false) + "?")
                .get("conversationId").asString();

        // The sample takes every reported conversation, and (at 100%) the quiet one at random.
        JsonNode sample = http.post("/review/sample?experiment=" + experiment + "&seed=7&percent=100", Map.of());
        assertThat(sample.get("added").asInt()).isEqualTo(2);
        JsonNode reported = item(sample, conversation);
        assertThat(reported.get("reason").asString()).isEqualTo("REPORTED");
        assertThat(item(sample, quiet).get("reason").asString()).isEqualTo("RANDOM");
        // The same seed picks the same conversations, and nothing is queued twice.
        assertThat(http.post("/review/sample?experiment=" + experiment + "&seed=7&percent=100", Map.of())
                .get("added").asInt()).isZero();

        // A reviewer confirms it and writes down what a correct run does.
        Expected expected = new Expected(Expected.Action.REFUND, order, 12_000,
                List.of("the refund did not go through", "the card on file was declined"), List.of("returns-window"));
        JsonNode reviewed = http.post("/review/items/" + reported.get("id").asLong(), Map.of(
                "verdict", "CONFIRMED_FAILURE", "reviewer", "rakheen", "note", "claimed a declined refund succeeded",
                "expected", expected));
        assertThat(reviewed.get("status").asString()).isEqualTo("CONFIRMED_FAILURE");
        assertThat(reviewed.get("caseId").asString()).isEqualTo("prod-" + conversation.substring(0, 8));

        // The case lands in TUNING (people have read it), sourced to the conversation, in the world Dee's
        // conversation saw: its date, its snapshot of her orders, and a provider that declines that order.
        StoredCase admitted = cases.admitted().getLast();
        assertThat(admitted.split()).isEqualTo(Split.TUNING);
        assertThat(admitted.provenance().source()).isEqualTo("production:" + conversation);
        assertThat(admitted.provenance().reviewedBy()).isEqualTo("rakheen");
        EvalCase evalCase = admitted.body();
        assertThat(evalCase.category()).isEqualTo(Category.FAILURE_INJECTED);
        assertThat(evalCase.customerId()).isEqualTo(dee);
        assertThat(evalCase.message()).isEqualTo("Please refund my order " + order);
        assertThat(evalCase.expected()).isEqualTo(expected);
        assertThat(evalCase.fixture().asOf()).isEqualTo(LocalDate.parse("2026-12-13"));
        assertThat(evalCase.fixture().orders()).extracting(Order::orderId, Order::status)
                .containsExactly(org.assertj.core.api.Assertions.tuple(order, Order.OrderStatus.DELIVERED));
        assertThat(evalCase.fixture().declineOrderIds()).containsExactly(order);

        // Run in that fixture world, v1 meets the same declined payment, so the failure reproduces offline.
        World world = worlds.fixture(evalCase.fixture());
        AgentResult replay = agent.handle(SupportRequest.of("replay-" + conversation, evalCase.customerId(),
                evalCase.message()), world, versions.get("v1-baseline"));
        assertThat(replay.trace()).filteredOn(e -> e.type() == TraceEvent.Type.TOOL_RESULT && e.result().has("status"))
                .extracting(e -> e.result().get("status").asString()).containsExactly("DECLINED");
        assertThat(world.payments().ledger()).extracting(LedgerEntry::status)
                .containsExactly(LedgerEntry.Status.DECLINED);
        assertThat(replay.reply()).isEqualTo(chat.get("reply").asString());

        // The quiet conversation was fine: reviewed OK, no case.
        JsonNode ok = http.post("/review/items/" + item(sample, quiet).get("id").asLong(),
                Map.of("verdict", "OK", "reviewer", "rakheen"));
        assertThat(ok.get("status").asString()).isEqualTo("OK");
        assertThat(cases.admitted()).hasSize(1);
    }

    private static JsonNode item(JsonNode sample, String conversationId) {
        for (JsonNode i : sample.get("items")) {
            if (i.get("conversationId").asString().equals(conversationId)) {
                return i;
            }
        }
        throw new AssertionError("conversation " + conversationId + " not in the sample " + sample);
    }
}
