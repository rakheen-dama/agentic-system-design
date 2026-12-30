package com.agenticsystemdesign.workflows.chain;

import static dev.langchain4j.agentic.AgenticServices.agentBuilder;
import static dev.langchain4j.agentic.AgenticServices.sequenceBuilder;

import com.agenticsystemdesign.workflows.Failures;
import com.agenticsystemdesign.workflows.TextGate;
import com.agenticsystemdesign.workflows.metered.MeteredModel;
import dev.langchain4j.agentic.Agent;
import dev.langchain4j.agentic.UntypedAgent;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.V;
import java.util.Map;

/** Facts from the notes, then a label, then the audio guide's text. The writers never see the notes. */
public final class ChainGraph {

    public interface FactsReader {
        @SystemMessage(Prompts.READ)
        @UserMessage(Prompts.FACTS)
        @Agent(name = "facts", outputKey = "facts")
        CheckedFacts read(@V("exhibit") Exhibit exhibit);
    }

    public interface LabelWriter {
        @SystemMessage(Prompts.WRITE)
        @UserMessage("{{entry}}\n{{facts}}\n\n" + Prompts.LABEL)
        @Agent(name = "label", outputKey = "label")
        String write(@V("entry") String entry, @V("facts") CheckedFacts facts);
    }

    public interface AudioWriter {
        @SystemMessage(Prompts.WRITE)
        @UserMessage("{{entry}}\n{{facts}}\n\nWall label:\n{{label}}\n\n" + Prompts.AUDIO)
        @Agent(name = "audio", outputKey = "audio")
        String write(@V("entry") String entry, @V("facts") CheckedFacts facts, @V("label") String label);
    }

    public record Texts(CheckedFacts facts, String label, String audio) { }

    /** @param why DONE, or STOPPED with the reason, and then there are no texts */
    public record Ending(String why, Texts texts) { }

    private ChainGraph() { }

    static UntypedAgent build(MeteredModel model) {
        return sequenceBuilder().subAgents(
                agentBuilder(FactsReader.class).chatModel(model.as("facts", 120, 0.0))
                        .outputGuardrails(new CheckedFacts.FactsGate()).build(),
                agentBuilder(LabelWriter.class).chatModel(model.as("label", 250, 0.0))
                        .outputGuardrails(new TextGate()).build(),
                agentBuilder(AudioWriter.class).chatModel(model.as("audio", 250, 0.0))
                        .outputGuardrails(new TextGate()).build())
                .output(scope -> new Texts((CheckedFacts) scope.readState("facts"),
                        scope.readState("label", ""), scope.readState("audio", "")))
                .build();
    }

    public static Ending run(MeteredModel model, Exhibit exhibit) {
        try {
            return new Ending("DONE", (Texts) build(model).invoke(
                    Map.of("exhibit", exhibit, "entry", exhibit.entry())));
        } catch (RuntimeException e) { // a bug of ours goes on as it is
            return new Ending("STOPPED: " + Failures.why(e).orElseThrow(() -> e), null);
        }
    }
}
