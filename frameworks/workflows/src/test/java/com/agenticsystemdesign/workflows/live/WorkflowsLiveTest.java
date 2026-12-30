package com.agenticsystemdesign.workflows.live;

import com.agenticsystemdesign.workflows.live.Measurement.Setup;
import com.agenticsystemdesign.workflows.live.Sets.Cases;
import com.agenticsystemdesign.workflows.metered.AgentProperties;
import dev.langchain4j.model.chat.ChatModel;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Asks the local model what the README's tables tell, and saves every answer in build/live. How good the answers are is
 * reported, not demanded: a test fails only if the model can't be asked. {@link Tables} makes the tables and the sheet for
 * the notices' reader.
 *
 * <pre>./gradlew :frameworks:workflows:liveTest --tests '*heldOutMessages'</pre>
 */
@Tag("live")
@SpringBootTest(webEnvironment = WebEnvironment.NONE, properties = "logging.level.com.agenticsystemdesign=error")
class WorkflowsLiveTest {

    @Autowired private ChatModel client;
    @Autowired private AgentProperties agent;

    @Test
    void thursdayInFiveWordings() throws Exception {
        measure(Sets.thursday());
    }

    @Test
    void heldOutMessages() throws Exception {
        measure(Sets.heldOutMessages());
    }

    @Test
    void heldOutObjects() throws Exception {
        measure(Sets.heldOutObjects());
    }

    @Test
    void compass() throws Exception {
        measure(Sets.compass());
    }

    @Test
    void contract() throws Exception {
        measure(Sets.contract());
    }

    @Test
    void rightNotices() throws Exception {
        measure(Sets.rightNotices());
    }

    @Test
    void noticesWithAFault() throws Exception {
        measure(Sets.faultyNotices());
    }

    private void measure(Cases<?> cases) throws Exception {
        String url = agent.ollama().baseUrl();
        String model = describe(url, agent.model().name());
        Setup setup = new Setup(commit(), Measurement.hashOf(Path.of("src/main"), Path.of("src/test")), model,
                agent.toString(), LocalDate.now());
        var saved = new Measurement(client, agent, Path.of("build/live"), () -> describe(url, agent.model().name()))
                .measure(cases, setup);
        Tables.table(cases, saved, Map.of()).forEach(System.out::println);
    }

    private static String commit() throws InterruptedException {
        try {
            Process git = new ProcessBuilder("git", "describe", "--always", "--dirty", "--abbrev=12", "--exclude=*").start();
            String said = new String(git.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
            return git.waitFor() == 0 ? said : "unknown";
        } catch (IOException e) {
            return "unknown"; // no git here: the hash of the sources still tells
        }
    }

    /** Which weights, on which Ollama. The address can hold a password, so of an error only its class is told. */
    static String describe(String baseUrl, String model) {
        for (JsonNode one : ask(baseUrl + "/api/tags").path("models")) {
            if (one.path("name").asString("").equals(model)) {
                return "%s (%.12s) on Ollama %s".formatted(model, one.path("digest").asString(""),
                        ask(baseUrl + "/api/version").path("version").asString(""));
            }
        }
        throw new IllegalStateException("Ollama doesn't have " + model);
    }

    private static JsonNode ask(String url) {
        try (HttpClient http = HttpClient.newHttpClient()) {
            return JsonMapper.shared().readTree(http.send(HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(10)).build(), HttpResponse.BodyHandlers.ofString()).body());
        } catch (Exception e) {
            throw new IllegalStateException("no answer from Ollama, so nothing is measured: is it running, and is "
                    + "OLLAMA_BASE_URL right? " + e.getClass().getSimpleName());
        }
    }
}
