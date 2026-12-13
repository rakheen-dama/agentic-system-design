package com.agenticsystemdesign.rag.trace;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.rag.RagProperties;
import com.agenticsystemdesign.rag.RagTest;
import com.agenticsystemdesign.rag.SeededWorld;
import com.agenticsystemdesign.rag.answer.AskResult;
import com.agenticsystemdesign.rag.answer.Assistant;
import com.agenticsystemdesign.rag.gateway.ModelAdapter;
import com.agenticsystemdesign.rag.gateway.ScriptedModel;
import com.agenticsystemdesign.rag.retrieve.SearchOptions;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.JsonNode;

/**
 * Component 13: before changing the design to make answers faster, look at where the time goes. Every stage of
 * the real pipeline (rewrite, embed, both searches, fusion, parents, rerank, selection, generation) is timed and
 * stored with what reached the prompt, by doc and revision, never the text. A trace is readable by its asker only.
 */
@RagTest
@Import(SeededWorld.class)
class AnswerTraceTest {

    @Autowired
    SeededWorld world;

    @Autowired
    Assistant assistant;

    @Autowired
    TraceStore traces;

    @Autowired
    ModelAdapter adapter;

    @Autowired
    RagProperties props;

    @Test
    void everyStageOfAnAnswerIsTimedInItsTrace() {
        world.seed();
        ScriptedModel model = (ScriptedModel) adapter;
        SearchOptions options = SearchOptions.defaults(props.retrieval());

        model.enqueueReply("""
                {"evidence": [], "answer": "Roll back with shipctl rollback [S1].", "missing": ""}""");
        AskResult first = assistant.ask("ana", null, "How do I undo a bad ledger deploy?", options);

        // A follow-up in the same conversation: its search is rewritten first, so the trace gains that stage.
        model.enqueueReply("""
                {"query": "What should I do if a schema migration is pending during a ledger rollback?"}""");
        model.enqueueReply("""
                {"evidence": [], "answer": "Don't use --skip-drain [S1].", "missing": ""}""");
        AskResult followUp = assistant.ask("ana", first.conversationId(), "What if a migration is pending?", options);

        Map<String, Object> trace = traces.find(followUp.traceId(), "ana").orElseThrow();
        List<String> stages = names((JsonNode) trace.get("stages"));
        assertThat(stages).containsSubsequence("rewrite", "embed", "fuse", "rerank", "select", "generate");
        assertThat(stages).contains("keyword", "vector", "parents");
        assertThat(((JsonNode) trace.get("stages")).valueStream())
                .allSatisfy(s -> assertThat(s.get("millis").asLong()).isNotNegative());
        assertThat(trace.get("searchQuery")).isEqualTo(
                "What should I do if a schema migration is pending during a ledger rollback?");

        // What reached the prompt, by doc and revision, without the passage text.
        JsonNode passages = ((JsonNode) trace.get("context")).get("passages");
        assertThat(passages.valueStream().map(p -> p.get("doc").asString())).contains("ledger-rollback");
        assertThat(passages.get(0).has("text")).isFalse();

        // The first question had no history, so no rewrite; and another user never sees ana's trace.
        assertThat(names((JsonNode) traces.find(first.traceId(), "ana").orElseThrow().get("stages")))
                .doesNotContain("rewrite");
        assertThat(traces.find(followUp.traceId(), "lee")).isEmpty();
    }

    private static List<String> names(JsonNode stages) {
        return stages.valueStream().map(s -> s.get("name").asString()).toList();
    }
}
