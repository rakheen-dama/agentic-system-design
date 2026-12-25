package com.agenticsystemdesign.promptchaining.naive;

import com.agenticsystemdesign.promptchaining.chain.FactsPrompt;
import com.agenticsystemdesign.promptchaining.check.FactSheet;
import com.agenticsystemdesign.promptchaining.check.TextKind;
import com.agenticsystemdesign.promptchaining.check.UncheckedAnswer;
import com.agenticsystemdesign.promptchaining.exhibit.Exhibit;
import com.agenticsystemdesign.promptchaining.exhibit.MakersFile;
import com.agenticsystemdesign.promptchaining.gateway.Message;
import com.agenticsystemdesign.promptchaining.gateway.ModelGateway;
import com.agenticsystemdesign.promptchaining.gateway.ModelRequest;
import com.agenticsystemdesign.promptchaining.gateway.ToolDefinition;
import com.agenticsystemdesign.promptchaining.run.Run;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Everything in one call, for comparison. It is a fair opponent: it asks for maker and year first, in the words and
 * with the schema of the chain's first step. By the time code can read those two fields, the texts are written.
 */
@Component
public class OnePrompt {

    private static final String SYSTEM = "You write the texts that go next to objects in a small harbour museum, in "
            + "British English. Use only what the catalogue and the curator's notes say.";

    private static final String THREE_TEXTS = """


            Then write three texts about this object:
            - label: the wall label, at most 50 words. Say what the object is, who made it and when.
            - audio: the audio guide text, at most 60 words, to be read aloud to a visitor in front of the object. \
            Say what the wall label says in spoken sentences of your own, and tell the visitor what to look at. \
            Say who made the object and when.
            - children: the audio guide text retold for children of about eight, at most 50 words. \
            Keep the maker's full name and the year.""";

    private final ModelGateway models;
    private final MakersFile makers;

    public OnePrompt(ModelGateway models, MakersFile makers) {
        this.models = models;
        this.makers = makers;
    }

    public UncheckedAnswer run(Run run, Exhibit exhibit) {
        String question = FactsPrompt.question("Give the two fields first:", exhibit, makers) + THREE_TEXTS;
        ObjectNode schema = FactsPrompt.schema(exhibit, makers);
        for (String text : List.of("label", "audio", "children")) {
            schema.withObject("properties").putObject(text).put("type", "string");
            schema.withArray("required").add(text);
        }

        List<Message> messages = List.of(Message.system(SYSTEM), Message.user(question));
        List<ToolDefinition> noTools = List.of();
        int maxReplyTokens = 600;
        boolean think = false;
        double temperature = 0;
        String reply = models.complete(run, new ModelRequest("ONE_PROMPT", messages, noTools, maxReplyTokens, think,
                schema, temperature)).content();

        JsonNode answer = FactSheet.json(reply);
        return new UncheckedAnswer(reply, Map.of(
                TextKind.LABEL, answer.path("label").asString(""),
                TextKind.AUDIO, answer.path("audio").asString(""),
                TextKind.CHILDREN, answer.path("children").asString("")));
    }
}
