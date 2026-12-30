package com.agenticsystemdesign.workflows.parallel;

import static dev.langchain4j.agentic.AgenticServices.agentBuilder;
import static dev.langchain4j.agentic.AgenticServices.parallelMapperBuilder;

import com.agenticsystemdesign.workflows.parallel.ReviewGraph.SectionReviewer;
import com.agenticsystemdesign.workflows.parallel.SectionResult.Read;
import dev.langchain4j.agentic.Agent;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.service.V;
import java.util.List;
import java.util.concurrent.Executor;

/** The tutorial's parallel mapper. */
public final class DocumentedReview {

    public interface Reviews {
        @Agent
        List<Read> all(@V("sections") List<Section> sections, @V("preamble") String preamble);
    }

    static Reviews build(ChatModel model, Executor three) {
        return parallelMapperBuilder(Reviews.class)
                .subAgents(agentBuilder(SectionReviewer.class).chatModel(model).build())
                .itemsProvider("sections")
                .executor(three)
                .build();
    }
}
