package com.agenticsystemdesign.parallelization.vote;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.parallelization.ScriptedApp;
import com.agenticsystemdesign.parallelization.gateway.ModelException;
import com.agenticsystemdesign.parallelization.gateway.ModelException.Kind;
import com.agenticsystemdesign.parallelization.gateway.ModelRequest;
import com.agenticsystemdesign.parallelization.gateway.ScriptedModel;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class VotingTest extends ScriptedApp {

    @Test
    void aMissingVoteShrinksTheSampleButNeverMakesAMajority() {
        JsonNode enough = vote("YES", "YES", "YES", "NO", "failed");
        assertThat(enough.path("decision").asString()).isEqualTo("YES");
        assertThat(enough.path("yes").asInt()).isEqualTo(3);
        assertThat(enough.path("no").asInt()).isEqualTo(1);
        assertThat(enough.path("askedFor").asInt()).isEqualTo(5);
        assertThat(enough.path("missing").valueStream().map(JsonNode::toString))
                .containsExactly("{\"id\":\"vote-5\",\"reason\":\"the model failed: scripted failure\"}");

        assertThat(model.received()).as("the same question five times; only the sampling differs")
                .extracting(ModelRequest::messages).hasSize(5).containsOnly(model.received().getFirst().messages());
        assertThat(model.received()).extracting(ModelRequest::temperature).containsOnly(0.8);
        ModelRequest asked = model.received().getFirst();
        assertThat(asked.messages().getLast().content())
                .contains("1.2 Quayside may change the fees", "Can Quayside raise the fees in the first year");
        assertThat(asked.responseSchema().path("properties").propertyNames()).as("the reasoning comes first")
                .containsExactly("reasoning", "answer");
        assertThat(get("/runs/" + enough.path("runId").asString()).path("totals").path("calls").asInt())
                .as("all five votes are paid for by one run").isEqualTo(5);

        assertThat(vote("NO", "YES", "NO", "failed", "NO").path("decision").asString()).isEqualTo("NO");

        JsonNode twoSurvivors = vote("YES", "YES", "failed", "failed", "failed");
        assertThat(twoSurvivors.path("decision").asString()).isEqualTo("UNDECIDED");
        assertThat(twoSurvivors.path("missing")).hasSize(3);
        assertThat(twoSurvivors.path("amongSurvivors").asString()).as("without the pattern: two calls that happened "
                + "to come back are unanimous").isEqualTo("YES");

        JsonNode oneSurvivor = vote("failed", "failed", "NO", "failed", "failed");
        assertThat(oneSurvivor.path("decision").asString()).isEqualTo("UNDECIDED");
        assertThat(oneSurvivor.path("no").asInt()).isEqualTo(1);
        assertThat(oneSurvivor.path("missing")).hasSize(4);
        assertThat(oneSurvivor.path("amongSurvivors").asString()).as("without the pattern: one answer of five is a "
                + "majority, whichever it is").isEqualTo("NO");

        JsonNode split = vote("YES", "YES", "NO", "NO", "MAYBE");
        assertThat(split.path("decision").asString()).isEqualTo("UNDECIDED");
        assertThat(split.path("missing").get(0).path("reason").asString()).as("a vote nobody can read isn't counted")
                .isEqualTo("the model's answer was unusable: it is neither YES nor NO");
    }

    private JsonNode vote(String... answers) {
        model.respondWith(request -> {
            String answer = answers[Integer.parseInt(request.purpose().substring("vote-".length())) - 1];
            if (answer.equals("failed")) {
                throw new ModelException(Kind.REJECTED, "scripted failure", null);
            }
            return ScriptedModel.reply("{\"reasoning\": \"Clause 1.3.\", \"answer\": \"%s\"}".formatted(answer));
        });
        return post("/votes", Map.of());
    }
}
