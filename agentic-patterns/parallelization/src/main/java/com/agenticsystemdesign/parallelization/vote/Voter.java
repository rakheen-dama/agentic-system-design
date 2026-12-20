package com.agenticsystemdesign.parallelization.vote;

import com.agenticsystemdesign.parallelization.fanout.Branch;
import com.agenticsystemdesign.parallelization.fanout.BranchFailures.UnusableAnswer;
import com.agenticsystemdesign.parallelization.gateway.Message;
import com.agenticsystemdesign.parallelization.gateway.ModelGateway;
import com.agenticsystemdesign.parallelization.gateway.ModelRequest;
import com.agenticsystemdesign.parallelization.gateway.ModelResponse;
import com.agenticsystemdesign.parallelization.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.parallelization.run.Run;
import java.util.List;
import java.util.stream.IntStream;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Asks the same question several times. The branches are identical on purpose; only the model's sampling makes them
 * differ, so the temperature is well above 0. The reasoning comes first in the reply, because the model writes in that
 * order: an answer written first could only be justified afterwards.
 */
public class Voter {

    private static final int MAX_OUTPUT_TOKENS = 250;
    private static final double TEMPERATURE = 0.8;

    private static final String SYSTEM = """
            Answer a yes/no question about a contract clause. Use only the text given. Reason first in one to three short
            sentences, then answer YES or NO.""";

    private static final String SCHEMA = """
            {"type": "object", "required": ["reasoning", "answer"], "properties": {
              "reasoning": {"type": "string"},
              "answer": {"type": "string", "enum": ["YES", "NO"]}}}""";

    /** One vote that was cast and can be counted. */
    public record Ballot(boolean yes, String reasoning) { }

    private final JsonMapper json;

    public Voter(JsonMapper json) {
        this.json = json;
    }

    public static List<String> ids(int votes) {
        if (votes <= 0) {
            throw new IllegalArgumentException("votes must be above 0, not " + votes);
        }
        return IntStream.rangeClosed(1, votes).mapToObj(n -> "vote-" + n).toList();
    }

    public List<Branch<Ballot>> branches(ModelGateway gateway, Run run, Question question, List<String> ids) {
        return ids.stream()
                .map(id -> new Branch<>(id, () -> parse(gateway.complete(run, request(id, question))))).toList();
    }

    private ModelRequest request(String id, Question question) {
        return new ModelRequest(id, List.of(Message.system(SYSTEM),
                Message.user(question.clauseText() + "\n\nQuestion: " + question.question())),
                List.of(), MAX_OUTPUT_TOKENS, false, json.readTree(SCHEMA), TEMPERATURE);
    }

    /** @throws UnusableAnswer for anything but a clear YES or NO: a vote nobody can read is a missing vote */
    private Ballot parse(ModelResponse reply) {
        if (reply.finishReason() == FinishReason.LENGTH) {
            throw new UnusableAnswer("cut off at " + MAX_OUTPUT_TOKENS + " tokens");
        }
        JsonNode vote;
        try {
            vote = json.readTree(reply.content());
        } catch (JacksonException e) {
            throw new UnusableAnswer("it isn't JSON");
        }
        String reasoning = vote.path("reasoning").stringValue("").strip();
        if (reasoning.isEmpty()) {
            throw new UnusableAnswer("it gives no reasoning");
        }
        return switch (vote.path("answer").asString("")) {
            case "YES" -> new Ballot(true, reasoning);
            case "NO" -> new Ballot(false, reasoning);
            default -> throw new UnusableAnswer("it is neither YES nor NO");
        };
    }
}
