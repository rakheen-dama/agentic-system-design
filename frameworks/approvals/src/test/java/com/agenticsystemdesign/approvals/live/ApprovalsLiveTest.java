package com.agenticsystemdesign.approvals.live;

import com.agenticsystemdesign.approvals.live.Measurement.Setup;
import com.agenticsystemdesign.approvals.metered.AgentProperties;
import dev.langchain4j.model.chat.ChatModel;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Plays the letters with the local model, and saves every answer in build/live. How many come out right is reported, not
 * demanded: a test fails only if the model can't be asked. A second start carries on where the first one stopped.
 * {@link Tables} prints the saved ones again.
 *
 * <pre>./gradlew :frameworks:approvals:liveTest --tests '*knownLetters'</pre>
 */
@Tag("live")
@SpringBootTest(webEnvironment = WebEnvironment.NONE, properties = {
        "spring.datasource.url=jdbc:h2:mem:live", "logging.level.com.agenticsystemdesign=error"})
class ApprovalsLiveTest {

    @Autowired private ChatModel client;
    @Autowired private AgentProperties agent;

    /** They were in use while the prompt was written, so what they show is no rate. */
    @Test
    void knownLetters() throws Exception {
        measure("known-letters");
    }

    /** By somebody who hasn't seen the prompt, after the code was approved. Run once. */
    @Test
    void freshLetters() throws Exception {
        measure("fresh-letters");
    }

    private void measure(String set) throws Exception {
        Path letters = Path.of("src/test/resources", set + ".json");
        Assumptions.assumeTrue(Files.exists(letters), () -> letters + " isn't written yet");
        List<Case> cases;
        try (var file = Files.newInputStream(letters)) {
            cases = Case.read(file);
        }
        String url = agent.ollama().baseUrl();
        Setup setup = new Setup(commit(), Measurement.hashOf(Path.of("src/main"), Path.of("src/test/java"), letters),
                cases, describe(url, agent.model().name()), agent.toString(), LocalDate.now());
        String name = set + "-" + setup.sources();
        var saved = new Measurement(client, agent, () -> describe(url, agent.model().name()))
                .measure(setup, Path.of("build/live", name + ".jsonl"));
        Tables.table(name, saved).forEach(System.out::println);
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
