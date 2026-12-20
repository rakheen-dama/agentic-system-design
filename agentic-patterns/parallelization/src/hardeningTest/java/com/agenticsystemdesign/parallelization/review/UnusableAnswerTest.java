package com.agenticsystemdesign.parallelization.review;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.parallelization.ScriptedApp;
import com.agenticsystemdesign.parallelization.gateway.ModelResponse;
import com.agenticsystemdesign.parallelization.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.parallelization.gateway.ScriptedModel;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** A reply nobody can use is a gap or a missing vote, never "nothing found" and never a guess. */
class UnusableAnswerTest extends ScriptedApp {

    private static final String FINDING =
            "{\"findings\": [{\"clause\": \"%s\", \"problem\": \"%s\", \"severity\": \"%s\"}]}";

    @Test
    void aSectionsReplyThatBreaksTheSchemaIsAGap() {
        for (String reply : List.of("Nothing to report.", "{\"findings\": [", "{}", "{\"findings\": \"none\"}",
                FINDING.formatted("3.2", "Not this section's clause.", "HIGH"), FINDING.formatted("1.2", " ", "HIGH"),
                FINDING.formatted("1.2", "A problem.", "SEVERE"),
                "{\"findings\": [{\"clause\": \"1.2\", \"problem\": false, \"severity\": \"HIGH\"}]}",
                "{\"findings\": [{\"clause\": 1.2, \"problem\": \"A problem.\", \"severity\": \"HIGH\"}]}")) {
            assertThat(gapFor(ScriptedModel.reply(reply))).as(reply).startsWith("the model's answer was unusable: ");
        }
        assertThat(gapFor(cutOff("{\"findings\": []}"))).as("valid, but cut off")
                .isEqualTo("the model's answer was unusable: cut off at 400 tokens");
    }

    private String gapFor(ModelResponse feesReply) {
        model.respondWith(request -> request.purpose().equals("fees") ? feesReply : reviewed(request));
        JsonNode review = post("/reviews", Map.of());
        assertThat(review.path("gaps")).hasSize(1);
        return review.path("gaps").get(0).path("reason").asString();
    }

    @Test
    void aVoteThatWasCutOffOrBreaksTheSchemaIsMissing() {
        model.respondWith(request -> switch (request.purpose()) {
            case "vote-1" -> cutOff("{\"reasoning\": \"Because\", \"answer\": \"YES\"}");
            case "vote-2" -> ScriptedModel.reply("YES");
            case "vote-3" -> ScriptedModel.reply("{\"answer\": \"YES\"}");
            case "vote-4" -> ScriptedModel.reply("{\"reasoning\": 3, \"answer\": \"YES\"}");
            default -> ScriptedModel.reply("{\"reasoning\": \"Because\", \"answer\": \"YES\"}");
        });
        JsonNode vote = post("/votes", Map.of());
        assertThat(vote.path("missing").valueStream().map(gap -> gap.path("id").asString()))
                .containsExactly("vote-1", "vote-2", "vote-3", "vote-4");
        assertThat(vote.path("yes").asInt()).isEqualTo(1);
    }

    private static ModelResponse cutOff(String content) {
        ModelResponse r = ScriptedModel.reply(content);
        return new ModelResponse(r.model(), r.content(), "", List.of(), FinishReason.LENGTH, r.usage(), 0, -1, 0);
    }
}
