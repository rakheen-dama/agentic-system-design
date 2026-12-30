package com.agenticsystemdesign.workflows.chain;

import static dev.langchain4j.agentic.AgenticServices.agentBuilder;
import static dev.langchain4j.agentic.AgenticServices.sequenceBuilder;

import com.agenticsystemdesign.workflows.metered.MeteredModel;
import com.fasterxml.jackson.annotation.JsonProperty;
import dev.langchain4j.agentic.Agent;
import dev.langchain4j.agentic.UntypedAgent;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.V;
import java.util.Map;

/** The tutorial's sequence: the first agent returns a record, and the next ones find it in the scope. */
public final class DocumentedChain {

    public record Facts(@JsonProperty(required = true) String maker,
                        @JsonProperty(required = true) Integer madeYear) { }

    public record Texts(Facts facts, String label, String audio) { }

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

    private DocumentedChain() { }

    static UntypedAgent build(MeteredModel model) {
        return sequenceBuilder().subAgents(
                agentBuilder(FactsReader.class).chatModel(model.as("facts", 250, null)).build(),
                agentBuilder(LabelWriter.class).chatModel(model.as("label", 250, null)).build(),
                agentBuilder(AudioWriter.class).chatModel(model.as("audio", 250, null)).build())
                .output(scope -> new Texts((Facts) scope.readState("facts"),
                        scope.readState("label", ""), scope.readState("audio", "")))
                .build();
    }

    public static Texts run(MeteredModel model, Exhibit exhibit) {
        return (Texts) build(model).invoke(Map.of("exhibit", exhibit, "entry", exhibit.entry()));
    }
}
