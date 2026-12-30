package com.agenticsystemdesign.workflows.parallel;

import static dev.langchain4j.agentic.AgenticServices.agentBuilder;
import static dev.langchain4j.agentic.AgenticServices.parallelMapperBuilder;

import com.agenticsystemdesign.workflows.metered.MeteredModel;
import com.agenticsystemdesign.workflows.parallel.ReviewGraph.SectionReviewer;
import com.agenticsystemdesign.workflows.parallel.SectionResult.Read;
import dev.langchain4j.agentic.Agent;
import dev.langchain4j.service.V;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/** The tutorial's parallel mapper. If one section fails, it throws, and nothing of the others comes back. */
public final class DocumentedReview {

    public interface Reviews {
        @Agent
        List<Read> all(@V("sections") List<Section> sections, @V("preamble") String preamble);
    }

    private DocumentedReview() { }

    static Reviews build(MeteredModel model, Executor three) {
        return parallelMapperBuilder(Reviews.class)
                .subAgents(agentBuilder(SectionReviewer.class).chatModel(model).build())
                .itemsProvider("sections")
                .executor(three)
                .build();
    }

    /** @param temperature null for the provider's own, as in the tutorial */
    public static ContractReview run(MeteredModel model, String contract, Double temperature) {
        List<Section> sections = Section.of(contract);
        try (var three = Executors.newFixedThreadPool(3)) {
            return ContractReview.of(sections, build(model.as("reviewer", 400, temperature), three)
                    .all(sections, Section.preamble(contract)));
        }
    }
}
