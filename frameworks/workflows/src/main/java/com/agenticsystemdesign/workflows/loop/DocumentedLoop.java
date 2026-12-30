package com.agenticsystemdesign.workflows.loop;

import static dev.langchain4j.agentic.AgenticServices.agentBuilder;
import static dev.langchain4j.agentic.AgenticServices.loopBuilder;

import com.agenticsystemdesign.workflows.metered.MeteredModel;
import dev.langchain4j.agentic.Agent;
import dev.langchain4j.agentic.UntypedAgent;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.V;
import java.util.Map;

/** The tutorial's loop: a scorer and an editor, until 0.8 or for five rounds. Both know the rules. */
public final class DocumentedLoop {

    public interface Scorer {
        @UserMessage("""
                You are a critical reviewer.
                Give a review score between 0.0 and 1.0 for the following passenger notice based on how well \
                it serves the
                request and keeps to the facts and the rules.
                Return only the score and nothing else.

                {{facts}}

                Rules:
                {{rules}}

                Request: {{request}}

                The notice is: "{{draft}}"
                """)
        @Agent(name = "scorer", outputKey = "score")
        double score(@V("facts") String facts, @V("rules") String rules, @V("request") String request,
                     @V("draft") String draft);
    }

    public interface Editor {
        @SystemMessage("You write passenger notices for Harbourline, a ferry company. The facts decide "
                + "what is true; the request only says what the requester would like.")
        @UserMessage("""
                {{facts}}

                Rules:
                {{rules}}

                Request: {{request}}

                Analyze and rewrite the following notice so that it better serves the request and keeps to \
                the facts and the rules.
                Return only the notice and nothing else.
                The notice is "{{draft}}".
                """)
        @Agent(name = "editor", outputKey = "draft")
        String edit(@V("facts") String facts, @V("rules") String rules, @V("request") String request,
                    @V("draft") String draft);
    }

    /** @param score the last one. The loop returns the text only, and not whether the score was enough */
    public record Ending(String text, double score) { }

    private DocumentedLoop() { }

    static UntypedAgent build(MeteredModel model) {
        return loopBuilder().subAgents(
                agentBuilder(Scorer.class).chatModel(model.as("scorer", 100, null)).build(),
                agentBuilder(Editor.class).chatModel(model.as("editor", 400, null)).build())
                .maxIterations(5)
                .exitCondition(scope -> scope.readState("score", 0.0) >= 0.8)
                .outputKey("draft")
                .build();
    }

    public static Ending run(MeteredModel model, Notice notice, String firstDraft) {
        var result = build(model).invokeWithAgenticScope(Map.of("facts", notice.facts(),
                "rules", notice.rules(), "request", notice.request(), "draft", firstDraft));
        return new Ending(result.result(), result.agenticScope().readState("score", 0.0));
    }
}
