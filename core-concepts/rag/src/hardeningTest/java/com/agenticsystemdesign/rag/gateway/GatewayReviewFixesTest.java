package com.agenticsystemdesign.rag.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.rag.AgentProperties;
import com.agenticsystemdesign.rag.budget.PriceTable;
import com.agenticsystemdesign.rag.budget.RunBudget;
import com.agenticsystemdesign.rag.tokens.TokenEstimator;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Review fixes in the gateway and the token estimate. */
class GatewayReviewFixesTest {

    @Test
    void anObserverThatThrowsAfterASuccessfulCallReleasesTheReservationOnce() {
        RunBudget budget = new RunBudget(1.0, 10);
        PriceTable prices = new PriceTable(Map.of("scripted", new AgentProperties.Price(0.1, 0.5, 0.01, 0.125, "")));
        ScriptedModel model = new ScriptedModel(8192);
        model.enqueueReply("ok");
        var gateway = new DefaultModelGateway(model, budget, prices,
                new AgentProperties.Retry(1, Duration.ZERO, Duration.ZERO), d -> { },
                (request, response) -> { throw new IllegalStateException("observer down"); });

        assertThatThrownBy(() -> gateway.complete(ModelRequest.of("r1", "t", List.of(Message.user("hi")))))
                .hasMessage("observer down");

        var totals = budget.totals("r1").orElseThrow();
        assertThat(totals.calls()).isEqualTo(1);
        assertThat(totals.failedCalls()).isZero();
        assertThat(totals.inFlightUsd()).isZero();
    }

    @Test
    void everyWordIsAtLeastOneToken() {
        String oneLetterWords = "a ".repeat(9_000);
        assertThat(TokenEstimator.estimate(oneLetterWords)).isGreaterThanOrEqualTo(9_000);
        // Ordinary prose is unchanged: more than one token per word already.
        String prose = "Roll back to the last healthy tag, then watch the ledger dashboard.";
        assertThat(TokenEstimator.estimate(prose)).isGreaterThan(prose.split(" ").length);
    }
}
