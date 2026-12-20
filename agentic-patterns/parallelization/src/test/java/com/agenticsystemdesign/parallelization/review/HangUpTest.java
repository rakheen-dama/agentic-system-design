package com.agenticsystemdesign.parallelization.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.agenticsystemdesign.parallelization.ScriptedApp;
import com.agenticsystemdesign.parallelization.gateway.AgentProperties;
import com.agenticsystemdesign.parallelization.gateway.ModelRequest;
import com.agenticsystemdesign.parallelization.gateway.TokenEstimator;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class HangUpTest extends ScriptedApp {

    private static final Map<String, Object> ONE_HANGS = Map.of("faults", Map.of("data-protection", "HANG"));

    @Autowired
    private Contract contract;

    @Autowired
    private SectionReviewer reviewer;

    @Autowired
    private AgentProperties agent;

    /** Asserted on what the far end of the socket saw: a cancelled Future says "cancelled" whether or not it closed. */
    @Test
    void aTimedOutBranchHangsUpOnTheModel() throws Exception {
        String runId = post("/reviews", ONE_HANGS).path("runId").asString();

        long answered = System.nanoTime();
        while (!stateOf(runId).equals("HUNG_UP") && sinceMs(answered) < 2_000) {
            Thread.sleep(10); // the JDK closes the socket a moment after the call has ended
        }
        assertThat(stateOf(runId)).isEqualTo("HUNG_UP");

        List<JsonNode> calls = calls(runId, "data-protection");
        assertThat(calls).extracting(call -> call.path("outcome").asString()).as("cancelled, and not retried")
                .containsExactly("CANCELLED");
        ModelRequest request = reviewer.request(contract.preamble(), contract.section("data-protection"));
        assertThat(calls.getFirst().path("costUsd").asDouble()).as("paid for at its worst case")
                .isCloseTo(agent.model().price().worstCase(TokenEstimator.estimate(request),
                        request.maxOutputTokens()), within(1e-12));

        // Without the pattern the answer is back, and the call behind it goes on.
        String naiveRunId = post("/reviews/naive", ONE_HANGS).path("runId").asString();
        assertThat(stateOf(naiveRunId)).isEqualTo("OPEN");

        // The demo can end such a call, and it isn't retried into another hang.
        releaseHangs();
        while (calls(naiveRunId, "data-protection").isEmpty()) {
            Thread.sleep(10);
        }
        assertThat(calls(naiveRunId, "data-protection")).extracting(call -> call.path("outcome").asString())
                .containsExactly("REJECTED");
    }

    private String stateOf(String runId) {
        return get("/demo/hangs").valueStream().filter(hang -> hang.path("runId").asString().equals(runId))
                .map(hang -> hang.path("state").asString()).findFirst().orElse("never connected");
    }

    private static long sinceMs(long nanoTime) {
        return Duration.ofNanos(System.nanoTime() - nanoTime).toMillis();
    }
}
