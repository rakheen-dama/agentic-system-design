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
 * logging every try to {@code trace_events} in Postgres.
 */
class GatewayHardeningTest extends HarnessTestSupport {

    @Autowired ModelGateway gateway;
    @Autowired Trace trace;

    @Test
    void aFailedAttemptIsChargedItsTriesAtWorstCaseAndTheNextIsPricedFromWhatIsLeft() {
        String runId = newTaskId();
        var request = new ModelRequest(runId, false, List.of(ChatMessage.system("You fix bugs in the shop."),
                ChatMessage.user("ISSUE-101: the checkout total goes negative with SAVE10.")), List.of(), 1024, 2);
        model.use(script().fails(Kind.OVERLOADED).fails(Kind.SERVER_ERROR).says("Found it in DiscountPolicy."));

        // Attempt 1: the 529 cost nothing, so the gateway retried it here; the 500 may have been billed, so it ends
        // the attempt, charged both tries at worst case, within the reservation it was priced at.
        ModelGateway.Attempt first = gateway.reserve(request, 0.50);
        assertThatThrownBy(() -> first.call(3, 1)).isInstanceOf(ModelCallException.class)
                .extracting(e -> ((ModelCallException) e).kind()).isEqualTo(Kind.SERVER_ERROR);
        // Attempt 2 (the workflow's) is priced from what is left.
        ModelGateway.Attempt second = gateway.reserve(request, 0.50 - first.chargedUsd());
        ModelTurn turn = second.call(3, 2);

        assertThat(turn.attempt()).isEqualTo(2);
        assertThat(turn.text()).isEqualTo("Found it in DiscountPolicy.");
        double worstCase = turn.worstCaseUsd();
        assertThat(first.reservedUsd()).isCloseTo(3 * worstCase, within(1e-9));
        assertThat(first.chargedUsd()).isCloseTo(2 * worstCase, within(1e-9));
        List<TraceEvent> rows = trace.events(runId);
        assertThat(rows).extracting(TraceEvent::attempt, TraceEvent::status)
                .containsExactly(tuple(1, CallLog.RETRIED),
                        tuple(1, CallLog.FAILED),
                        tuple(2, CallLog.OK));
        assertThat(rows.get(0).costUsd()).isCloseTo(worstCase, within(1e-6));  // failed tries at worst case
        assertThat(rows.get(1).costUsd()).isCloseTo(worstCase, within(1e-6));
        double actual = rows.get(2).costUsd();
        assertThat(actual).isLessThan(worstCase);
        // Each attempt is charged its own tries; the trace holds them all, and is the metered spend.
        assertThat(turn.costUsd()).isCloseTo(actual, within(1e-6));
        assertThat(rows.stream().mapToDouble(TraceEvent::costUsd).sum())
                .isCloseTo(first.chargedUsd() + turn.costUsd(), within(3e-6));
        assertThat(rows.get(2).usage().estimatedInputTokens()).isEqualTo(turn.usage().estimatedInputTokens())
                .isPositive();
    }
}
