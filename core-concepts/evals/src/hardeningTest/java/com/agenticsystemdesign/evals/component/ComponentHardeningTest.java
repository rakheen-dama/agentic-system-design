package com.agenticsystemdesign.evals.component;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.agenticsystemdesign.evals.agent.TraceEvent;
import com.agenticsystemdesign.evals.agent.TraceEvent.Type;
import com.agenticsystemdesign.evals.component.Attribution.Cause;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Retrieval metrics and failure attribution on hand-made inputs. */
class ComponentHardeningTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void precisionAndRecallAtK() {
        List<String> retrieved = List.of("returns-window", "shipping", "returns-window", "refund-method", "warranty");
        List<String> relevant = List.of("returns-window", "refund-method");
        // Duplicates count once: the top 3 distinct are returns-window, shipping, refund-method.
        assertThat(RetrievalMetrics.precisionAtK(retrieved, relevant, 3)).isCloseTo(2.0 / 3, within(1e-12));
        assertThat(RetrievalMetrics.recallAtK(retrieved, relevant, 3)).isEqualTo(1.0);
        assertThat(RetrievalMetrics.recallAtK(retrieved, relevant, 1)).isEqualTo(0.5);
        assertThat(RetrievalMetrics.precisionAtK(List.of("returns-window"), relevant, 5)).isEqualTo(0.2);
        assertThat(RetrievalMetrics.recallAtK(List.of(), List.of(), 5)).isEqualTo(1.0);
    }

    @Test
    void attributionNeedsBothTheSearchAndTheGoldRun() {
        List<TraceEvent> missedEarbuds = search("[{\"doc_id\":\"returns-window\"}]");
        List<String> relevant = List.of("opened-earbuds");

        assertThat(Attribution.attribute(missedEarbuds, relevant, true).cause()).isEqualTo(Cause.RETRIEVAL_MISS);
        assertThat(Attribution.attribute(missedEarbuds, relevant, false).cause()).isEqualTo(Cause.GENERATION);
        assertThat(Attribution.attribute(missedEarbuds, relevant, null).cause()).isEqualTo(Cause.UNKNOWN);
        assertThat(Attribution.attribute(missedEarbuds, List.of(), true).cause()).isEqualTo(Cause.UNKNOWN);

        List<TraceEvent> found = search("[{\"doc_id\":\"opened-earbuds\"},{\"doc_id\":\"returns-window\"}]");
        Attribution.Finding f = Attribution.attribute(found, relevant, true);
        assertThat(f.cause()).isEqualTo(Cause.GENERATION);
        assertThat(f.explanation()).isEqualTo("search returned every relevant policy [opened-earbuds]");
        // No search at all is a retrieval miss too (the agent never looked).
        assertThat(Attribution.attribute(List.of(), relevant, true).cause()).isEqualTo(Cause.RETRIEVAL_MISS);
    }

    private static List<TraceEvent> search(String result) {
        return List.of(new TraceEvent(1, Type.TOOL_CALL, "search_policy", JSON.readTree("{\"query\":\"q\"}"), null,
                        null),
                new TraceEvent(2, Type.TOOL_RESULT, "search_policy", null, JSON.readTree(result), null));
    }
}
