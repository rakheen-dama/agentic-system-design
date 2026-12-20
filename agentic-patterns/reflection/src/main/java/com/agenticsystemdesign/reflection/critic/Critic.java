package com.agenticsystemdesign.reflection.critic;

import com.agenticsystemdesign.reflection.brief.Fact;
import com.agenticsystemdesign.reflection.critic.Review.Answer;
import com.agenticsystemdesign.reflection.gateway.Message;
import com.agenticsystemdesign.reflection.gateway.ModelException;
import com.agenticsystemdesign.reflection.gateway.ModelGateway;
import com.agenticsystemdesign.reflection.gateway.ModelRequest;
import com.agenticsystemdesign.reflection.run.LimitException;
import com.agenticsystemdesign.reflection.run.Run;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Asks the model two closed questions about a notice and checks the answers. The critic is a witness, not a judge: it
 * gives no score, it doesn't say which version is better, and what it can't prove it doesn't get to decide.
 */
@Component
public class Critic {

    /** Probed word for word on the demo's drafts: another wording is another critic. */
    static final String QUESTION = """
            Check the notice against the facts. For each of the two rules, first copy the words of the notice that come closest
            to breaking it, exactly as they are written, or leave the quote empty if nothing comes close. Then name the fact, say
            why in one sentence, and give the verdict: VIOLATED or OK.
            - OVERPROMISED: the notice promises more than a COMMITMENT fact allows.
            - CONTRADICTED: the notice says something that a CONFIRMED fact rules out. Leaving a fact out is OK.""";

    private static final String SYSTEM = "You check passenger notices for a ferry company. Use only the facts given.";
    private static final int MAX_OUTPUT_TOKENS = 600;

    private final ModelGateway models;
    private final JsonMapper json;

    public Critic(ModelGateway models, JsonMapper json) {
        this.models = models;
        this.json = json;
    }

    /** At most two calls: the question, and one repair when the answer can't be used. */
    public Review review(Run run, ReviewPacket packet) {
        return ask(run, "critic", List.of(Message.system(SYSTEM), Message.user(
                Fact.lines(packet.facts()) + "\n\nNotice:\n" + packet.draft() + "\n\n" + QUESTION)), packet);
    }

    /** Not public: whoever picks the messages could show the critic more than the packet. */
    Review ask(Run run, String purpose, List<Message> messages, ReviewPacket packet) {
        JsonNode schema = schema(packet);
        String reply = call(run, purpose, messages, schema);
        Review first = read(reply, packet);
        if (!first.needsRepair()) {
            return first;
        }
        List<Message> again = new ArrayList<>(messages);
        again.add(Message.assistant(reply));
        again.add(Message.user(repairMessage(first)));
        try {
            return first.repairedBy(read(call(run, purpose + "-repair", again, schema), packet));
        } catch (LimitException | ModelException e) {
            if (!first.readable()) {
                throw e;
            }
            return first; // what it proved still counts, and what it didn't prove keeps the run from passing
        }
    }

    private String call(Run run, String purpose, List<Message> messages, JsonNode schema) {
        return models.complete(run, new ModelRequest(purpose, messages, null, MAX_OUTPUT_TOKENS, false, schema, 0.0))
                .content();
    }

    private static String repairMessage(Review review) {
        String reasons = review.readable()
                ? review.unproven().stream().map(u -> "- " + u.criterion() + ": " + u.reason())
                        .collect(Collectors.joining("\n"))
                : "- it is not the JSON object that was asked for";
        return "Your reply can't be used as it is:\n" + reasons
                + "\nGive the whole reply again. Copy each quote exactly from the notice, 3 to 40 words.";
    }

    /** One required object per criterion, so none can be skipped, with the evidence before the verdict. */
    private JsonNode schema(ReviewPacket packet) {
        ObjectNode criteria = json.createObjectNode();
        for (Criterion criterion : Criterion.values()) {
            ObjectNode fields = json.createObjectNode();
            fields.putObject("quote").put("type", "string");
            ObjectNode fact = fields.putObject("fact").put("type", "string");
            packet.factsFor(criterion).forEach(f -> fact.withArray("enum").add(f.id()));
            fields.putObject("why").put("type", "string");
            fields.putObject("verdict").put("type", "string").putArray("enum").add("OK").add("VIOLATED");
            criteria.set(criterion.name(), strictObject(fields));
        }
        return strictObject(criteria);
    }

    private ObjectNode strictObject(ObjectNode properties) {
        ObjectNode object = json.createObjectNode().put("type", "object").put("additionalProperties", false);
        properties.propertyNames().forEach(object.putArray("required")::add);
        object.set("properties", properties);
        return object;
    }

    private Review read(String reply, ReviewPacket packet) {
        List<Answer> answers = new ArrayList<>();
        try {
            JsonNode root = json.readTree(reply);
            for (Criterion criterion : Criterion.values()) {
                JsonNode answer = root.path(criterion.name());
                String verdict = answer.path("verdict").asString("");
                if (!verdict.equals("OK") && !verdict.equals("VIOLATED")) {
                    return Review.NONE;
                }
                answers.add(new Answer(verdict.equals("VIOLATED"), new Finding(criterion,
                        answer.path("fact").asString(""), answer.path("quote").asString(""),
                        answer.path("why").asString(""))));
            }
        } catch (JacksonException e) {
            return Review.NONE;
        }
        return Review.of(packet, answers);
    }
}
