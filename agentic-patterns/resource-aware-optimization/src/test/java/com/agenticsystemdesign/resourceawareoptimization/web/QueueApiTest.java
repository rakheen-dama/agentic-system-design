package com.agenticsystemdesign.resourceawareoptimization.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.agenticsystemdesign.resourceawareoptimization.gateway.ModelAdapter;
import com.agenticsystemdesign.resourceawareoptimization.gateway.ModelRequest;
import com.agenticsystemdesign.resourceawareoptimization.gateway.ModelResponse;
import com.agenticsystemdesign.resourceawareoptimization.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.resourceawareoptimization.gateway.ModelResponse.Usage;
import com.agenticsystemdesign.resourceawareoptimization.gateway.ScriptedModel;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Step 4, the whole pattern: one queue, one budget, two ways to spend it. */
@SpringBootTest(properties = {"agent.model.provider=scripted", "agent.budget-usd=0.008"})
@AutoConfigureMockMvc
class QueueApiTest {

    /** What qwen3.5:4b wrote for each note of the queue, and what it took (Ollama 0.40.22, 2026-12-20). */
    record Recorded(String note, boolean think, int cached, int output, long modelMs, String content) { }

    @Autowired
    MockMvc mvc;

    @Autowired
    ModelAdapter model;

    @Autowired
    JsonMapper json;

    @BeforeEach
    void theModelRepeatsWhatTheRealOneSaid() throws Exception {
        List<Recorded> readings = json.readValue(new ClassPathResource("recorded-readings.json").getInputStream(),
                new TypeReference<>() { });
        ((ScriptedModel) model).respondWith(request -> readings.stream()
                .filter(r -> r.think() == request.think() && r.note().equals(note(request))).findFirst()
                .map(r -> new ModelResponse("recorded", r.content(), "", List.of(), FinishReason.STOP,
                        new Usage(0, r.output(), r.cached(), 0), 0, r.modelMs(), 0)).orElseThrow());
    }

    @Test
    void theBudgetThatRunsOutHalfwayOnTheExpensivePathCoversTheWholeQueueWithTheCascade() throws Exception {
        JsonNode expensive = run("THINK_ALWAYS");
        assertThat(expensive.at("/report/notRead").asInt()).as("orders nobody read, easy ones among them").isEqualTo(6);
        assertThat(expensive.at("/report/right").asInt()).isEqualTo(6);

        JsonNode cascade = run("CASCADE");
        assertThat(cascade.at("/report/notRead").asInt()).isZero();
        assertThat(cascade.at("/report/right").asInt()).isEqualTo(10);
        assertThat(cascade.at("/budgetUsd").asDouble()).isEqualTo(expensive.at("/budgetUsd").asDouble());
        for (JsonNode run : List.of(expensive, cascade)) {
            assertThat(run.at("/report/shadowUsd").asDouble()).isPositive().isLessThanOrEqualTo(0.008);
            assertThat(run.at("/report/billedUsd").asDouble()).isZero();
        }

        for (JsonNode reply : cascade.path("replies")) {
            JsonNode attempts = reply.path("attempts");
            boolean passed = attempts.path(0).path("outcome").asString().equals("PASSED");
            assertThat(attempts.size()).as("%s: a second reading if, and only if, the first failed",
                    reply.path("id").asString()).isEqualTo(passed ? 1 : 2);
        }

        // Q-02: FAST swapped two products at one price. The sums agree, so nobody looked again.
        JsonNode q02 = cascade.at("/replies/1");
        assertThat(q02.path("text").asString()).isEqualTo(
                "Accepted: 15 A5 notebooks (ruled), 25 A5 notebooks (plain). Read by FAST.");
        assertThat(cascade.at("/report/wrong").asInt()).isEqualTo(1);
        assertThat(expensive.at("/report/wrong").asInt()).as("THINK reads every note, this one too").isZero();
        // Q-10: both tiers read it right, and the form is mistyped.
        assertThat(cascade.at("/report/toPerson").asInt()).isEqualTo(1);
        assertThat(cascade.at("/report/ofWhichRight").asInt()).isEqualTo(1);

        JsonNode cheap = run("FAST_ONLY");
        assertThat(cheap.at("/report/right").asInt()).as("cheapest of all, and nobody reads again").isEqualTo(6);
        assertThat(cheap.at("/report/toPerson").asInt()).isEqualTo(5);
        assertThat(cheap.at("/report/wrong").asInt()).isEqualTo(1);
    }

    private JsonNode run(String policy) throws Exception {
        return json.readTree(mvc.perform(local(post("/queue/run"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"policy\": \"" + policy + "\"}")).andReturn().getResponse()
                .getContentAsString());
    }

    /** As the demo sends it: to the app's own address, on the port it listens on. */
    private static MockHttpServletRequestBuilder local(MockHttpServletRequestBuilder request) {
        return request.header("Host", "127.0.0.1:8097").with(sent -> {
            sent.setLocalPort(8097);
            return sent;
        });
    }

    private static String note(ModelRequest request) {
        return request.messages().getLast().content();
    }
}
