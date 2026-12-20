package com.agenticsystemdesign.parallelization;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.parallelization.vote.Question;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

/**
 * One review and one vote on the real model. What the model says is printed, not gated; what the harness promises
 * about it is asserted.
 */
@Tag("live")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LiveParallelizationTest {

    private static final Set<String> PLANTED = Set.of("1.2", "3.2", "5.1");

    @LocalServerPort
    private int port;

    @Autowired
    private Question question;

    @Test
    void reviewsTheContractAndVotesOnTheClause() throws IOException {
        JsonNode review = post("/reviews");
        JsonNode vote = post("/votes");

        List<String> clauses = review.path("findings").valueStream().map(f -> f.path("clause").asString()).toList();
        System.out.println(review.path("text").asString());
        System.out.printf("planted problems found: %d of %d, others: %s%n",
                PLANTED.stream().filter(clauses::contains).count(), PLANTED.size(),
                clauses.stream().filter(clause -> !PLANTED.contains(clause)).toList());
        System.out.println("timing: " + review.path("timing"));
        System.out.printf("vote: %s (expected %s), %d YES, %d NO, %d missing%n", vote.path("decision").asString(),
                question.expected(), vote.path("yes").asInt(), vote.path("no").asInt(), vote.path("missing").size());
        System.out.println("Ollama: " + ollamaParallel());

        long notDone = review.path("branches").valueStream()
                .filter(branch -> !branch.path("outcome").asString().equals("DONE")).count();
        assertThat(review.path("branches")).hasSize(5);
        assertThat(review.path("gaps")).as("every section that wasn't read is named").hasSize((int) notDone);
        assertThat(review.path("status").asString().equals("COMPLETE")).isEqualTo(notDone == 0);
        assertThat(vote.path("yes").asInt() + vote.path("no").asInt() + vote.path("missing").size()).isEqualTo(5);
        for (JsonNode run : List.of(run(review), run(vote))) {
            JsonNode totals = run.path("totals");
            assertThat(totals.path("costUsd").asDouble()).isPositive()
                    .isLessThanOrEqualTo(totals.path("budgetUsd").asDouble());
        }
    }

    /** How many requests Ollama chose to serve at once when it loaded the model. */
    private static String ollamaParallel() throws IOException {
        Path log = Path.of(System.getProperty("user.home"), ".ollama", "logs", "server.log");
        if (!Files.isReadable(log)) {
            return "parallel=unknown";
        }
        try (var lines = Files.lines(log)) {
            return lines.filter(line -> line.contains("MLX request scheduler"))
                    .reduce((_, last) -> last).map(line -> line.replaceAll(".*(parallel=\\d+).*", "$1"))
                    .orElse("parallel=unknown");
        }
    }

    private JsonNode post(String path) {
        return http().post().uri(path).body(Map.of()).retrieve().body(JsonNode.class);
    }

    private JsonNode run(JsonNode response) {
        return http().get().uri("/runs/" + response.path("runId").asString()).retrieve().body(JsonNode.class);
    }

    private RestClient http() {
        return RestClient.create("http://127.0.0.1:" + port);
    }
}
