package com.agenticsystemdesign.workflows.parallel;

import static com.agenticsystemdesign.workflows.Failures.instead;
import static dev.langchain4j.agentic.AgenticServices.agentBuilder;
import static dev.langchain4j.agentic.AgenticServices.parallelMapperBuilder;

import com.agenticsystemdesign.workflows.metered.MeteredModel;
import com.agenticsystemdesign.workflows.parallel.SectionResult.Missing;
import com.agenticsystemdesign.workflows.parallel.SectionResult.Read;
import com.agenticsystemdesign.workflows.parallel.SectionResult.ReviewGate;
import dev.langchain4j.agentic.Agent;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.V;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/** One reviewer for each section of a contract, three at a time. A missing section is named. */
public final class ReviewGraph {

    public interface SectionReviewer {
        String TASK = """
                You review one section of a contract for Pellworth Teas, the customer. Look for one kind of \
                problem only: a term that
                lets Quayside act against Pellworth's interest while Pellworth can't prevent it, or that \
                gives Quayside a right and
                Pellworth a clearly worse one.
                A term that binds both sides equally, or that puts a duty on Quayside, is not a problem. \
                Don't suggest improvements and
                don't mention what the section leaves out. Most sections have no problem: then return an \
                empty list.
                For each problem give the clause number, one short sentence, and a severity.""";

        @SystemMessage(TASK)
        @UserMessage("Contract: {{preamble}}\n\n{{section}}")
        @Agent(name = "reviewer")
        Read review(@V("section") Section section, @V("preamble") String preamble);
    }

    public interface Reviews {
        @Agent
        List<SectionResult> all(@V("sections") List<Section> sections, @V("preamble") String preamble);
    }

    private ReviewGraph() { }

    static Reviews build(MeteredModel model, Executor three) {
        var reviewer = agentBuilder(SectionReviewer.class).chatModel(model.as("reviewer", 400, 0.0))
                .outputGuardrails(new ReviewGate()).build();
        return parallelMapperBuilder(Reviews.class).subAgents(reviewer)
                .itemsProvider("sections")
                .executor(three)
                .errorHandler(failed -> instead(failed, Missing::new))
                .build();
    }

    /** The threads belong to this run and end with it. */
    public static ContractReview run(MeteredModel model, String contract) {
        List<Section> sections = Section.of(contract);
        try (var three = Executors.newFixedThreadPool(3)) {
            return ContractReview.of(sections, build(model, three).all(sections, Section.preamble(contract)));
        }
    }
}
