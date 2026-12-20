package com.agenticsystemdesign.parallelization;

import com.agenticsystemdesign.parallelization.gateway.ModelAdapter;
import com.agenticsystemdesign.parallelization.gateway.ModelRequest;
import com.agenticsystemdesign.parallelization.gateway.ModelResponse;
import com.agenticsystemdesign.parallelization.gateway.ScriptedModel;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

/** The whole app over HTTP, on a scripted model that answers by purpose. A broken guarantee usually means a hang. */
@Timeout(60) // plenty for a slow machine: C3 and C4 wait out three deadlines of 2 s
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "agent.model.provider=scripted", "agent.retry.base-delay=1ms", "agent.fan-out.branch-deadline=2s"})
public abstract class ScriptedApp {

    private static final Map<String, String> PROBLEMS = Map.of(
            "fees", finding("1.2", "Fees can rise on 7 days' notice."),
            "data-protection", finding("3.2", "Customer data can go to partners."),
            "termination", finding("5.1", "Quayside can leave on 14 days' notice."));

    @LocalServerPort
    private int port;

    @Autowired
    private ModelAdapter adapter;

    protected ScriptedModel model;

    @BeforeEach
    void script() {
        model = (ScriptedModel) adapter;
        model.reset();
        model.respondWith(ScriptedApp::reviewed);
    }

    /** So that no call leaked by the naive review outlives its test. */
    @AfterEach
    protected void releaseHangs() {
        http().delete().uri("/demo/hangs").retrieve().toBodilessEntity();
    }

    /** One finding for each section with a planted problem, an empty list for the two fair ones. */
    public static ModelResponse reviewed(ModelRequest request) {
        return ScriptedModel.reply("{\"findings\": [%s]}".formatted(PROBLEMS.getOrDefault(request.purpose(), "")));
    }

    private static String finding(String clause, String problem) {
        return "{\"clause\": \"%s\", \"problem\": \"%s\", \"severity\": \"HIGH\"}".formatted(clause, problem);
    }

    protected JsonNode post(String path, Object body) {
        return http().post().uri(path).body(body).retrieve().body(JsonNode.class);
    }

    protected JsonNode get(String path) {
        return http().get().uri(path).retrieve().body(JsonNode.class);
    }

    /** The model calls in a run's trace that were made for one branch. */
    protected List<JsonNode> calls(String runId, String branch) {
        return get("/runs/" + runId).path("trace").valueStream().map(event -> event.path("data"))
                .filter(call -> call.path("purpose").asString("").equals(branch)).toList();
    }

    private RestClient http() {
        return RestClient.create("http://127.0.0.1:" + port);
    }
}
