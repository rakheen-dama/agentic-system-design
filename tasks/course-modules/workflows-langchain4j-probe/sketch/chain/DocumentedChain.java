package com.agenticsystemdesign.workflows.chain;

import static dev.langchain4j.agentic.AgenticServices.agentBuilder;
import static dev.langchain4j.agentic.AgenticServices.sequenceBuilder;

import com.fasterxml.jackson.annotation.JsonProperty;
import dev.langchain4j.agentic.Agent;
import dev.langchain4j.agentic.UntypedAgent;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.V;

/** The tutorial's sequence: the first agent returns a record, and the next ones find it in the scope. */
public final class DocumentedChain {

    public record Facts(@JsonProperty(required = true) String maker, @JsonProperty(required = true) Integer madeYear) { }

    public interface FactsReader {
        @SystemMessage(Prompts.READ)
        @UserMessage(Prompts.FACTS)
        @Agent(name = "facts", outputKey = "facts")
        Facts read(@V("exhibit") Exhibit exhibit);
    }

    public interface LabelWriter {
        @SystemMessage(Prompts.WRITE)
        @UserMessage("{{entry}}\n{{facts}}\n\n" + Prompts.LABEL)
        @Agent(name = "label", outputKey = "label")
        String write(@V("entry") String entry, @V("facts") Facts facts);
    }

    public interface AudioWriter {
        @SystemMessage(Prompts.WRITE)
        @UserMessage("{{entry}}\n{{facts}}\n\nWall label:\n{{label}}\n\n" + Prompts.AUDIO)
        @Agent(name = "audio", outputKey = "audio")
        String write(@V("entry") String entry, @V("facts") Facts facts, @V("label") String label);
    }

    static UntypedAgent build(ChatModel model) {
        return sequenceBuilder().subAgents(
                agentBuilder(FactsReader.class).chatModel(model).build(),
                agentBuilder(LabelWriter.class).chatModel(model).build(),
                agentBuilder(AudioWriter.class).chatModel(model).build())
                .output(scope -> scope.readState("facts") + "\n" + scope.readState("label") + "\n" + scope.readState("audio"))
                .build();
    }
}
