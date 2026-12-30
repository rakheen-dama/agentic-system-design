package com.agenticsystemdesign.workflows;

import static com.agenticsystemdesign.workflows.Meters.meter;
import static com.agenticsystemdesign.workflows.Meters.run;
import static dev.langchain4j.test.mock.MockChatModel.thatResponds;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.workflows.chain.ChainGraph;
import com.agenticsystemdesign.workflows.loop.DocumentedLoop;
import com.agenticsystemdesign.workflows.loop.NoticeGraph;
import com.agenticsystemdesign.workflows.metered.MeteredModel;
import com.agenticsystemdesign.workflows.parallel.ReviewGraph;
import com.agenticsystemdesign.workflows.route.DocumentedRoute;
import com.agenticsystemdesign.workflows.route.Fits.Team;
import com.agenticsystemdesign.workflows.route.RouteGraph;
import dev.langchain4j.model.chat.Capability;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.test.mock.MockChatModel;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/**
 * Every request as the model gets it, beside the ones that were measured. An upgrade of the framework that adds a
 * sentence, changes a schema or drops a setting is seen here first.
 */
class PromptsTest {

    private static final String ACCUSES = """
            {"overpromised": {"quote": "%s", "why": "Because.", "verdict": "VIOLATED"},
             "contradicted": {"quote": "", "why": "", "verdict": "OK"}}""";

    private final StringBuilder all = new StringBuilder();

    @Test
    void theModelReadsOurWordsOnly() throws Exception {
        String message = "I can't make Thursday, please cancel it.";
        String thomas = "{\"maker\": \"Thomas Varrick\", \"madeYear\": 1866}";
        Examples.Draft cards = Examples.draft("cards-hold-boats").orElseThrow();
        record("route", thatResponds("{\"candidates\": []}"), model -> RouteGraph.run(model, message, null));
        for (Team team : Team.values()) {
            record("route, " + team, thatResponds("x"), model -> RouteGraph.run(model, message, team));
        }
        record("route, the tutorial's", thatResponds("UNKNOWN"),
                model -> DocumentedRoute.run(DocumentedRoute.Tutorial.class, model, message));
        record("route, the rival's", thatResponds("UNKNOWN"),
                model -> DocumentedRoute.run(DocumentedRoute.Rival.class, model, message));
        record("chain", thatResponds(thomas).thenResponds(thomas.replace("Thomas", "Edith")).thenResponds("A label.")
                .thenResponds("A guide."), model -> ChainGraph.run(model, Examples.exhibit("compass").orElseThrow()));
        record("parallel, one section", thatResponds("{\"findings\": []}"),
                model -> ReviewGraph.run(model, Examples.CONTRACT.substring(0, Examples.CONTRACT.indexOf("\n## Service"))));
        record("loop", thatResponds(ACCUSES.formatted("we will hold every sailing")).thenResponds("x").thenResponds("x")
                .thenResponds("x"), model -> NoticeGraph.run(model, cards.notice(), cards.first()));
        record("loop, the tutorial's", thatResponds("0.5").thenResponds("x").thenResponds("0.9"),
                model -> DocumentedLoop.run(model, cards.notice(), cards.first()));

        try (var saved = PromptsTest.class.getResourceAsStream("/prompts.txt")) {
            assertThat(all.toString()).isEqualTo(new String(saved.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    private void record(String name, MockChatModel model, Consumer<MeteredModel> graph) {
        graph.accept(meter(model.withSupportedCapabilities(Capability.RESPONSE_FORMAT_JSON_SCHEMA), run()));
        for (ChatRequest request : model.requests()) {
            all.append("######## %s; temperature %s, at most %d tokens\n".formatted(name, request.temperature(),
                    request.maxOutputTokens()));
            request.messages().forEach(message -> all.append(message).append('\n'));
            all.append("tools ").append(request.toolSpecifications()).append("\nformat ").append(request.responseFormat())
                    .append("\n\n");
        }
    }
}
