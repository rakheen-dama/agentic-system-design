package com.agenticsystemdesign.resourceawareoptimization.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.agenticsystemdesign.resourceawareoptimization.gateway.ModelAdapter;
import com.agenticsystemdesign.resourceawareoptimization.gateway.ScriptedModel;
import com.agenticsystemdesign.resourceawareoptimization.orders.Order;
import com.agenticsystemdesign.resourceawareoptimization.orders.OrderBook;
import com.agenticsystemdesign.resourceawareoptimization.orders.Product;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(properties = {"agent.model.provider=scripted", "agent.budget-usd=0.008"})
@AutoConfigureMockMvc
class QueueApiEdgesTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    ModelAdapter model;

    @Autowired
    OrderBook book;

    @Autowired
    JsonMapper json;

    @BeforeEach
    void reset() {
        ((ScriptedModel) model).reset();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"policy\": \"NOPE\"}", "{\"policy\": \"CASCADE_HAIKU\"}",
            "{\"policy\": \"CASCADE\", \"set\": \"nope\"}", "{\"set\": \"queue\"}", "{}", "not json",
            "{\"policy\": \"CASCADE\", \"budgetUsd\": 0}", "{\"policy\": \"CASCADE\", \"budgetUsd\": -1}",
            "{\"policy\": \"CASCADE\", \"budgetUsd\": \"NaN\"}", "{\"policy\": \"CASCADE\", \"budgetUsd\": \"lots\"}"})
    void aBadRequestIsRefusedBeforeAnyCall(String body) throws Exception {
        assertThat(mvc.perform(post(body)).andReturn().getResponse().getStatus()).isEqualTo(400);
        assertThat(((ScriptedModel) model).received()).isEmpty();
    }

    /** The filter is part of the app, not only of {@code LocalOnlyTest}'s setup. */
    @Test
    void theAppRefusesARunForAnotherHost() throws Exception {
        assertThat(mvc.perform(post("{\"policy\": \"FAST_ONLY\"}").header("Host", "evil.example")).andReturn()
                .getResponse().getStatus()).isEqualTo(403);
        assertThat(((ScriptedModel) model).received()).isEmpty();
    }

    @Test
    void aRequestCanLowerTheBudgetAndNotRaiseIt() throws Exception {
        for (String asked : List.of("5", "0.001")) {
            JsonNode run = run("{\"policy\": \"FAST_ONLY\", \"budgetUsd\": " + asked + "}");
            assertThat(run.path("budgetUsd").asDouble()).isEqualTo(Math.min(Double.parseDouble(asked), 0.008));
            assertThat(run.path("budgetDollars").asString()).isEqualTo("shadow");
        }
    }

    /** No reading, no right order, no price ratio: the report has gaps then, and no division by zero. */
    @Test
    void aQueueNobodyCouldAffordToReadStillGetsItsReport() throws Exception {
        JsonNode run = run("{\"policy\": \"CASCADE\", \"budgetUsd\": 0.000001}");
        assertThat(run.at("/report/notRead").asInt()).isEqualTo(12);
        assertThat(run.at("/report/perRightOrder").isNull()).isTrue();
        assertThat(run.at("/report/cheapFirst").isNull()).isTrue();
        assertThat(run.at("/report/tiers/0/meanUsd").asDouble()).isZero();
    }

    private JsonNode run(String body) throws Exception {
        return json.readTree(mvc.perform(post(body)).andReturn().getResponse().getContentAsString());
    }

    private static MockHttpServletRequestBuilder post(String body) {
        return MockMvcRequestBuilders.post("/queue/run").header("Host", "127.0.0.1:8097")
                .contentType(MediaType.APPLICATION_JSON).content(body);
    }

    /** A typo in a fixture would look like a mistake of the model's. */
    @Test
    void everyRightAnswerAddsUpToItsFormExceptTheOneTheShopMistyped() {
        for (String set : new String[] {"queue", "fresh"}) {
            for (Order order : book.orders(set)) {
                Map<String, Integer> right = book.rightUnits().get(order.id());
                int units = right.values().stream().mapToInt(Integer::intValue).sum();
                int pence = right.entrySet().stream()
                        .mapToInt(line -> line.getValue() * Product.bySku(line.getKey()).orElseThrow().pence()).sum();
                assertThat(units).as(order.id()).isEqualTo(order.formUnits() + (order.id().equals("Q-10") ? 10 : 0));
                assertThat(pence).as(order.id()).isEqualTo(order.formPence());
            }
        }
    }

    @Test
    void theOrderFormsDoNotGiveTheAnswersAway() throws Exception {
        String orders = mvc.perform(get("/orders").header("Host", "localhost:8097")).andReturn().getResponse().getContentAsString();
        assertThat(orders).contains("Q-12").doesNotContain("PN-GEL");
    }
}
