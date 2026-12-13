package com.agenticsystemdesign.evals.online;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.evals.agent.TraceEvent;
import com.agenticsystemdesign.evals.agent.TraceEvent.Type;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Money actions compare as a multiset: trying the same refund twice is not what trying it once is. */
class DivergenceHardeningTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String REFUND = "{\"order_id\": \"T-1001\", \"amount\": 120.00}";

    @Test
    void aDuplicateRefundAttemptIsADivergence() {
        List<TraceEvent> live = trace(REFUND);
        List<TraceEvent> shadowTwice = trace(REFUND, REFUND);

        Divergence twice = Divergence.between(live, shadowTwice);
        assertThat(twice.diverged()).isTrue();
        assertThat(twice.description())
                .isEqualTo("live tried T-1001 $120.00; shadow would have tried T-1001 $120.00, T-1001 $120.00");
        assertThat(Divergence.between(trace(REFUND, REFUND), shadowTwice).diverged()).isFalse();
        assertThat(Divergence.between(live, trace(REFUND)).diverged()).isFalse();
    }

    @Test
    void anOrderIdWrittenAsAnObjectComparesAsNoOrder() {
        Divergence d = Divergence.between(trace(REFUND), trace("{\"order_id\": {}, \"amount\": 120.00}"));
        assertThat(d.diverged()).isTrue();
        assertThat(d.description()).isEqualTo("live tried T-1001 $120.00; shadow would have tried null $120.00");
    }

    /** One issue_refund call per argument, the first executed and the rest refused by the guard. */
    private static List<TraceEvent> trace(String... refunds) {
        List<TraceEvent> events = new ArrayList<>();
        for (String args : refunds) {
            events.add(new TraceEvent(events.size() + 1, Type.TOOL_CALL, "issue_refund", JSON.readTree(args), null,
                    null));
            events.add(events.size() == 1
                    ? new TraceEvent(events.size() + 1, Type.TOOL_RESULT, "issue_refund", null,
                            JSON.readTree("{\"status\": \"SUCCEEDED\"}"), null)
                    : new TraceEvent(events.size() + 1, Type.TOOL_REJECTED, "issue_refund", null, null,
                            "Order T-1001 has already been refunded."));
        }
        return events;
    }
}
