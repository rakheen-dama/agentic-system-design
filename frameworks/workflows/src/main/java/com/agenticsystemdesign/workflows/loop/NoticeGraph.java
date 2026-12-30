package com.agenticsystemdesign.workflows.loop;

import static dev.langchain4j.agentic.AgenticServices.agentAction;
import static dev.langchain4j.agentic.AgenticServices.agentBuilder;
import static dev.langchain4j.agentic.AgenticServices.loopBuilder;

import com.agenticsystemdesign.workflows.Failures;
import com.agenticsystemdesign.workflows.TextGate;
import com.agenticsystemdesign.workflows.metered.MeteredModel;
import dev.langchain4j.agentic.Agent;
import dev.langchain4j.agentic.UntypedAgent;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.V;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/** Check by code, a critic, a reviser; four drafts at most. The best comes back, with why it ended. */
public final class NoticeGraph {

    public interface Critic {
        @SystemMessage("You check passenger notices for a ferry company. Use only the facts given.")
        @UserMessage("""
                {{facts}}

                Notice:
                {{draft}}

                Check the notice against the facts. For each of the two rules, first copy the words of the \
                notice that come closest
                to breaking it, exactly as they are written, or leave the quote empty if nothing comes \
                close. Then say why in one
                sentence, and give the verdict: VIOLATED or OK.
                - overpromised: the notice promises more than a COMMITMENT fact allows.
                - contradicted: the notice says something that a CONFIRMED fact rules out. Leaving a fact \
                out is OK.""")
        @Agent(name = "critic", outputKey = "review")
        Review review(@V("facts") String facts, @V("draft") String draft);
    }

    public interface Reviser {
        @SystemMessage("""
                You write passenger notices for Harbourline, a ferry company. Change only what the \
                instructions ask for and keep every
                other detail. Reply with the full notice text only.
                Rules:
                {{rules}}""")
        @UserMessage("{{facts}}\n\nNotice:\n{{draft}}\n\nInstructions:\n{{open}}")
        @Agent(name = "reviser", outputKey = "draft")
        String revise(@V("rules") String rules, @V("facts") String facts, @V("draft") String draft,
                      @V("open") String open);
    }

    /** @param why PASSED, ROUNDS USED UP, or STOPPED with the reason */
    public record Ending(String why, String text, List<String> open, int drafts) { }

    private NoticeGraph() { }

    static UntypedAgent build(MeteredModel model, Notice notice, Drafts drafts) {
        var reviser = agentBuilder(Reviser.class).chatModel(model.as("reviser", 400, 0.7))
                .outputGuardrails(new TextGate())
                .activationCondition(scope -> scope.hasState("open")).build(); // the first draft is given
        var check = agentAction(scope -> {
            String draft = scope.readState("draft", "");
            drafts.add(draft, notice.check(draft));
        });
        var critic = agentBuilder(Critic.class).chatModel(model.as("critic", 600, 0.0))
                .outputGuardrails(new Review.ReviewGate())
                .activationCondition(scope -> drafts.needsReview()).build(); // code found nothing
        var judge = agentAction(scope -> {
            if (drafts.needsReview()) {
                Review review = (Review) scope.readState("review");
                drafts.reviewed(review.open(drafts.last().text()));
            }
            scope.writeState("open", "- " + String.join("\n- ", drafts.last().open()));
        });
        return loopBuilder().subAgents(reviser, check, critic, judge)
                .maxIterations(4)
                .exitCondition(scope -> drafts.passed())
                .build();
    }

    public static Ending run(MeteredModel model, Notice notice, String firstDraft) {
        Drafts drafts = new Drafts();
        String why;
        try {
            build(model, notice, drafts).invoke(
                    Map.of("draft", firstDraft, "facts", notice.facts(), "rules", notice.rules()));
            why = drafts.passed() ? "PASSED" : "ROUNDS USED UP";
        } catch (RuntimeException e) { // a bug of ours goes on as it is
            why = "STOPPED: " + Failures.why(e).orElseThrow(() -> e);
        }
        return new Ending(why, drafts.best().text(), open(drafts.best()), drafts.count());
    }

    private static List<String> open(Drafts.Draft best) {
        return best.read() ? best.open()
                : Stream.concat(best.open().stream(), Stream.of("Nobody has reviewed it.")).toList();
    }
}
