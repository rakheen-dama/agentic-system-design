package com.agenticsystemdesign.agentsandharnesses.gateway;

import static com.agenticsystemdesign.agentsandharnesses.support.ScriptedModel.script;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.within;

import com.agenticsystemdesign.agentsandharnesses.contracts.ChatMessage;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelCallException;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelCallException.Kind;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelTurn;
import com.agenticsystemdesign.agentsandharnesses.contracts.Trace;
import com.agenticsystemdesign.agentsandharnesses.contracts.TraceEvent;
import com.agenticsystemdesign.agentsandharnesses.support.HarnessTestSupport;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Hardening, not the lesson (C5 shows the budget in a run): the gateway as the app wires it, on the scripted model,
 * reading earlier attempts back from {@code trace_events} in Postgres.
 */
class GatewayHardeningTest extends HarnessTestSupport {

    @Autowired ModelGateway gateway;
    @Autowired Trace trace;

    @Test
    void aRetriedModelCallIsChargedAtWorstCase() {
        String runId = newTaskId();
        var request = new ModelRequest(runId, false, List.of(ChatMessage.system("You fix bugs in the shop."),
                ChatMessage.user("ISSUE-101: the checkout total goes negative with SAVE10.")), List.of(), 1024, 2);
        model.use(script().fails(Kind.OVERLOADED).fails(Kind.SERVER_ERROR).says("Found it in DiscountPolicy."));

        // Activity attempt 1: the 529 cost nothing, so the gateway retried it here; the 500 may have been billed, so
        // it ends the attempt and goes to Temporal.
        assertThatThrownBy(() -> gateway.call(request, 3, 1, 0.50)).isInstanceOf(ModelCallException.class)
                .extracting(e -> ((ModelCallException) e).kind()).isEqualTo(Kind.SERVER_ERROR);
        // Activity attempt 2 left no row: its worker died mid-call, or timed out and may still be trying. Activity
        // attempt 3, maybe on another worker, reads all of that back from the call log.
        ModelTurn turn = gateway.call(request, 3, 3, 0.50);

        assertThat(turn.attempt()).isEqualTo(3);
        assertThat(turn.text()).isEqualTo("Found it in DiscountPolicy.");
        double worstCase = turn.worstCaseUsd();
        List<TraceEvent> rows = trace.events(runId);
        assertThat(rows).extracting(TraceEvent::attempt, TraceEvent::status)
                .containsExactly(tuple(1, CallLog.RETRIED),
                        tuple(1, CallLog.FAILED),
                        tuple(3, CallLog.OK));
        assertThat(rows.get(0).costUsd()).isCloseTo(worstCase, within(1e-6));  // failed tries at worst case
        assertThat(rows.get(1).costUsd()).isCloseTo(worstCase, within(1e-6));
        double actual = rows.get(2).costUsd();
        assertThat(actual).isLessThan(worstCase);
        // Two failed tries at worst case, every try attempt 2 could make (agent.retry.max-attempts: 3), and what the
        // reply really cost.
        assertThat(turn.costUsd()).isCloseTo(2 * worstCase + 3 * worstCase + actual, within(3e-6));
        assertThat(rows.get(2).usage().estimatedInputTokens()).isEqualTo(turn.usage().estimatedInputTokens())
                .isPositive();
    }
}
