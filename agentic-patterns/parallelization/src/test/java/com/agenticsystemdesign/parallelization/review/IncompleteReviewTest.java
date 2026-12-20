package com.agenticsystemdesign.parallelization.review;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.parallelization.ScriptedApp;
import com.agenticsystemdesign.parallelization.fanout.BranchResult;
import com.agenticsystemdesign.parallelization.fanout.Coverage;
import com.agenticsystemdesign.parallelization.gateway.ModelResponse;
import com.agenticsystemdesign.parallelization.gateway.ScriptedModel;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class IncompleteReviewTest extends ScriptedApp {

    private static final Map<String, Object> ONE_HANGS_ONE_FAILS =
            Map.of("faults", Map.of("data-protection", "HANG", "termination", "ERROR"));

    @Test
    void aMissingSectionIsNamedInsteadOfReadingAsNoProblem() {
        model.respondWith(request -> {
            pause(60);
            ModelResponse r = reviewed(request);
            return new ModelResponse(r.model(), r.content(), "", List.of(), r.finishReason(), r.usage(), 0, 10, 0);
        });

        // Without the pattern: the same two sections are missing, and the answer says it is complete.
        JsonNode naive = post("/reviews/naive", ONE_HANGS_ONE_FAILS);
        assertThat(naive.path("text").asString()).contains("complete", "1 issue found", "1.2")
                .doesNotContainIgnoringCase("data protection").doesNotContainIgnoringCase("termination");

        // With it: both are named, with the reason.
        JsonNode review = post("/reviews", ONE_HANGS_ONE_FAILS);
        assertThat(review.path("status").asString()).isEqualTo("PARTIAL");
        assertThat(review.path("text").asString()).startsWith("INCOMPLETE: 3 of 5 sections reviewed.")
                .containsPattern("Data protection \\(timed out after [2-9](\\.\\d)? s\\)") // later on a slow machine
                .contains("Termination (the model failed: 500 (injected))",
                        "In the reviewed sections: 1 issue found: 1.2")
                .doesNotContainIgnoringCase("no issues");
        assertThat(texts(review.path("gaps"), "id")).containsExactly("data-protection", "termination");
        assertThat(texts(review.path("findings"), "clause")).as("only from sections that were read")
                .containsExactly("1.2");
        assertThat(texts(review.path("branches"), "outcome"))
                .containsExactly("DONE", "DONE", "TIMED_OUT", "DONE", "MODEL_ERROR");
        assertThat(calls(review.path("runId").asString(), "termination")).as("it was tried three times")
                .extracting(call -> call.path("outcome").asString())
                .containsExactly("RETRYABLE", "RETRYABLE", "RETRYABLE");

        // Where the time went: for a call that never finished, the model's share isn't known and isn't guessed.
        JsonNode timing = review.path("timing");
        assertThat(timing.path("wallMs").asLong()).isBetween(2_000L, 10_000L);
        JsonNode fees = branch(timing, "fees");
        assertThat(fees.path("outputTokens").asInt()).isPositive();
        assertThat(fees.path("modelMs").asLong()).isEqualTo(10);
        assertThat(fees.path("waitingAndOverheadMs").asLong()).isGreaterThanOrEqualTo(45)
                .isEqualTo(fees.path("latencyMs").asLong() - 10);
        assertThat(timing.path("branches").valueStream().map(b -> b.path("waitingForSlotMs").asLong()))
                .as("five branches, three slots: somebody waits for a call to end").anyMatch(ms -> ms >= 45);
        JsonNode hung = branch(timing, "data-protection");
        assertThat(hung.path("latencyMs").asLong()).isGreaterThanOrEqualTo(1_900);
        assertThat(hung.path("waitingAndOverheadMs").isNull()).isTrue();

        // A review that read everything says what it found, in the contract's order.
        model.respondWith(ScriptedApp::reviewed);
        assertThat(post("/reviews", Map.of()).path("text").asString())
                .containsSubsequence("5 of 5 sections", "3 issues found: ", "1.2", "3.2", "5.1")
                .doesNotContainIgnoringCase("no issues");

        // Only a review that read everything may say that there is nothing to find.
        model.respondWith(request -> ScriptedModel.reply("{\"findings\": []}"));
        JsonNode clean = post("/reviews", Map.of());
        assertThat(clean.path("status").asString()).isEqualTo("COMPLETE");
        assertThat(clean.path("text").asString()).contains("5 of 5 sections", "No issues found.");
        assertThat(post("/reviews", fail("data-protection", "termination")).path("text").asString())
                .startsWith("INCOMPLETE").doesNotContainIgnoringCase("no issues");

        // Gaps come from the plan, not from errors: a result that is simply not there is a gap too.
        Coverage lost = Coverage.of(List.of("fees", "liability"),
                List.of(new BranchResult.Done<>("fees", "read", Duration.ZERO)), 1);
        assertThat(lost.level()).isEqualTo(Coverage.Level.PARTIAL);
        assertThat(lost.gaps()).containsExactly(new Coverage.Gap("liability", "no result came back"));
    }

    @Test
    void tooFewSectionsGiveNoVerdictAndKeepWhatWasFound() {
        JsonNode review = post("/reviews", fail("service-levels", "liability", "termination"));
        assertThat(review.path("status").asString()).isEqualTo("INSUFFICIENT");
        assertThat(review.path("text").asString()).startsWith("NO VERDICT: only 2 of 5 sections reviewed")
                .containsSubsequence("2 issues found: ", "1.2", "3.2");
    }

    private static Map<String, Object> fail(String... sections) {
        return Map.of("faults", Arrays.stream(sections).collect(Collectors.toMap(id -> id, id -> "ERROR")));
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private static JsonNode branch(JsonNode timing, String id) {
        return timing.path("branches").valueStream().filter(b -> b.path("branch").asString().equals(id))
                .findFirst().orElseThrow();
    }

    private static List<String> texts(JsonNode array, String field) {
        return array.valueStream().map(item -> item.path(field).asString()).toList();
    }
}
