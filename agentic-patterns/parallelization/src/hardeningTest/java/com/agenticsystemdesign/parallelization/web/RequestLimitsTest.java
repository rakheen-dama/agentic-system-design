package com.agenticsystemdesign.parallelization.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.agenticsystemdesign.parallelization.ScriptedApp;
import com.agenticsystemdesign.parallelization.gateway.ScriptedModel;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.HttpClientErrorException;
import tools.jackson.databind.JsonNode;

class RequestLimitsTest extends ScriptedApp {

    @Test
    void aRequestThatMakesNoSenseIsRefusedBeforeAnyCall() {
        for (Map<String, Object> bad : List.<Map<String, Object>>of(Map.of("slots", 0), Map.of("slots", 9),
                Map.of("budgetUsd", -1), Map.of("budgetUsd", 0), Map.of("faults", Map.of("fee", "HANG")))) {
            assertThat(statusOf("/reviews", bad)).as("%s", bad).isEqualTo(400);
        }
        assertThat(statusOf("/reviews/naive", Map.of("faults", Map.of("fee", "HANG")))).isEqualTo(400);
        assertThat(statusOf("/votes", Map.of("faults", Map.of("vote-6", "ERROR")))).isEqualTo(400);
        assertThat(statusOf("/votes", Map.of("faults", Collections.singletonMap("vote-1", null)))).isEqualTo(400);
        assertThat(model.received()).isEmpty();
    }

    private int statusOf(String path, Object body) {
        return catchThrowableOfType(HttpClientErrorException.class, () -> post(path, body)).getStatusCode().value();
    }

    @Test
    void aRequestChoosesItsSlotsAndCanOnlyLowerTheBudget() {
        CountDownLatch allFive = new CountDownLatch(5);
        model.respondWith(request -> {
            allFive.countDown();
            try {
                assertThat(allFive.await(1, TimeUnit.SECONDS)).as("all five at once").isTrue();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            return reviewed(request);
        });
        JsonNode review = post("/reviews", Map.of("slots", 5, "budgetUsd", 0.01));
        assertThat(review.path("status").asString()).isEqualTo("COMPLETE");
        assertThat(review.path("cost").path("capUsd").asDouble()).isEqualTo(0.01);
        assertThat(review.path("cost").path("spentUsd").asDouble()).isPositive();
        assertThat(post("/reviews", Map.of("budgetUsd", 5)).path("cost").path("capUsd").asDouble()).isEqualTo(0.02);
    }

    /** With a lower step limit, branches that fail would use up the calls of one that doesn't. */
    @Test
    void theStepLimitLeavesEveryBranchAllItsAttempts() {
        Map<String, String> allFail = Map.of("fees", "ERROR", "service-levels", "ERROR", "data-protection", "ERROR",
                "liability", "ERROR", "termination", "ERROR");
        String runId = post("/reviews", Map.of("faults", allFail)).path("runId").asString();
        assertThat(get("/runs/" + runId).path("totals").path("calls").asInt()).isEqualTo(15);
    }

    @Test
    void aFaultHitsTheVoteItIsAimedAt() {
        model.respondWith(request -> ScriptedModel.reply(
                "{\"reasoning\": \"Because\", \"answer\": \"YES\"}"));
        JsonNode missing = post("/votes", Map.of("faults", Map.of("vote-3", "ERROR"))).path("missing");
        assertThat(missing.valueStream().map(gap -> gap.path("id").asString())).containsExactly("vote-3");
    }
}
