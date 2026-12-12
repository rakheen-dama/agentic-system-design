package com.agenticsystemdesign.llmfundamentals.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.llmfundamentals.AgentProperties.Price;
import com.agenticsystemdesign.llmfundamentals.AgentProperties.Retry;
import com.agenticsystemdesign.llmfundamentals.budget.BudgetExceededException;
import com.agenticsystemdesign.llmfundamentals.budget.PriceTable;
import com.agenticsystemdesign.llmfundamentals.budget.RunBudget;
import com.agenticsystemdesign.llmfundamentals.budget.StepLimitExceededException;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelAdapter.DeltaKind;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Component 1 and 2: the gateway retries what can be retried, and the run's limits hold before a call. */
class DefaultModelGatewayTest {

    private final ScriptedModel model = new ScriptedModel(8192);
    private final List<Duration> waits = new ArrayList<>();
    private final PriceTable prices = new PriceTable(Map.of("scripted", new Price(1.0, 5.0, 0.1, 1.25, "test")));

    private DefaultModelGateway gateway(RunBudget budget) {
        return new DefaultModelGateway(model, budget, prices,
                new Retry(3, Duration.ofMillis(100), Duration.ofSeconds(2)), waits::add);
    }

    private static ModelRequest request(String runId) {
        return ModelRequest.of(runId, "test", List.of(Message.user("hello"))).withMaxOutputTokens(100);
    }

    @Test
    void retriesAServerErrorThenSucceeds() {
        model.enqueueFailure(ModelException.forStatus(503, null, "overloaded")).enqueueReply("hi");

        ModelResponse response = gateway(new RunBudget(1.0, 8)).complete(request("r1"));

        assertThat(response.content()).isEqualTo("hi");
        assertThat(waits).hasSize(1);
        assertThat(model.received()).hasSize(2);
    }

    @Test
    void waitsAtLeastAsLongAsRetryAfterOnARateLimit() {
        model.enqueueFailure(ModelException.forStatus(429, Duration.ofSeconds(5), "slow down")).enqueueReply("ok");

        gateway(new RunBudget(1.0, 8)).complete(request("r1"));

        assertThat(waits.getFirst()).isGreaterThanOrEqualTo(Duration.ofSeconds(5));
    }

    @Test
    void givesUpAfterMaxAttempts() {
        for (int i = 0; i < 3; i++) {
            model.enqueueFailure(ModelException.forStatus(500, null, "boom"));
        }
        RunBudget budget = new RunBudget(1.0, 8);

        assertThatThrownBy(() -> gateway(budget).complete(request("r1")))
                .isInstanceOf(ModelUnavailableException.class).hasMessageContaining("3 attempt");
        assertThat(budget.totals("r1").orElseThrow().failedCalls()).isEqualTo(3);
    }

    @Test
    void doesNotRetryABadRequest() {
        model.enqueueFailure(ModelException.forStatus(400, null, "bad schema"));

        assertThatThrownBy(() -> gateway(new RunBudget(1.0, 8)).complete(request("r1")))
                .isInstanceOf(ModelUnavailableException.class);
        assertThat(waits).isEmpty();
    }

    @Test
    void pricesEveryCallAndAddsItToTheRun() {
        model.enqueueReply("x".repeat(70)); // ~20 output tokens
        RunBudget budget = new RunBudget(1.0, 8);

        ModelResponse r = gateway(budget).complete(request("r1"));

        double expected = (r.usage().inputTokens() * 1.0 + r.usage().outputTokens() * 5.0) / 1_000_000;
        assertThat(r.costUsd()).isEqualTo(expected);
        assertThat(budget.totals("r1").orElseThrow().costUsd()).isEqualTo(expected);
    }

    @Test
    void refusesACallThatCouldTakeTheRunPastItsBudget() {
        // Worst case for 100 output tokens at $5/MTok is $0.0005 plus input: more than the $0.0001 cap.
        RunBudget budget = new RunBudget(0.0001, 8);

        assertThatThrownBy(() -> gateway(budget).complete(request("r1")))
                .isInstanceOf(BudgetExceededException.class);
        assertThat(model.received()).as("refused before sending").isEmpty();
    }

    @Test
    void stopsAtTheStepLimitEvenWhileRetrying() {
        for (int i = 0; i < 3; i++) {
            model.enqueueFailure(ModelException.forStatus(503, null, "busy"));
        }
        RunBudget budget = new RunBudget(1.0, 2);

        assertThatThrownBy(() -> gateway(budget).complete(request("r1")))
                .isInstanceOf(StepLimitExceededException.class);
        assertThat(model.received()).hasSize(2);
    }

    @Test
    void aLimitThatIsNotAPositiveNumberIsIgnored() {
        // Review finding: Math.min(NaN, x) is NaN, and "spent + worst > NaN" is never true.
        RunBudget budget = new RunBudget(0.50, 8);
        budget.open("nan", Double.NaN, 0);
        budget.open("negative", -1.0, -3);

        assertThat(budget.totals("nan").orElseThrow().budgetUsd()).isEqualTo(0.50);
        assertThat(budget.totals("nan").orElseThrow().maxSteps()).isEqualTo(8);
        assertThat(budget.totals("negative").orElseThrow().budgetUsd()).isEqualTo(0.50);
    }

    @Test
    void aModelWithoutAPriceIsRefusedInsteadOfCostingNothing() {
        // Review finding: an unpriced model cost $0, so the budget cap could never trip.
        PriceTable table = new PriceTable(Map.of("scripted", new Price(1.0, 5.0, 0.1, 1.25, "test")));

        assertThatThrownBy(() -> table.priceOf("claude-something-else"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("agent.pricing");
    }

    @Test
    void theWorstCaseCountsInputAtTheCacheWritePriceWhenThatIsHigher() {
        // Anthropic bills the cached system prefix as a cache write (1.25x input) on a miss.
        assertThat(prices.worstCase("scripted", 1_000_000, 0)).isEqualTo(1.25);
    }

    @Test
    void aCallThatFailsAfterStreamingIsChargedItsWorstCaseAndNotRetried() {
        // Review finding: a retry after a mid-stream failure replayed text to the client and the spend went unrecorded.
        ModelAdapter flaky = new ScriptedModel(8192) {
            @Override
            public ModelResponse complete(ModelRequest request, StreamListener listener) {
                listener.onDelta(DeltaKind.CONTENT, "Yes, you can");
                throw ModelException.network("connection reset", null);
            }
        };
        RunBudget budget = new RunBudget(1.0, 8);
        var gateway = new DefaultModelGateway(flaky, budget, prices,
                new Retry(3, Duration.ofMillis(100), Duration.ofSeconds(2)), waits::add);
        List<String> seen = new ArrayList<>();

        assertThatThrownBy(() -> gateway.complete(request("r1"), (kind, text) -> seen.add(text)))
                .isInstanceOf(ModelUnavailableException.class).hasMessageContaining("after streaming");
        assertThat(seen).containsExactly("Yes, you can");
        assertThat(budget.totals("r1").orElseThrow().costUsd()).isPositive();
        assertThat(waits).isEmpty();
    }

    @Test
    void concurrentCallsOnOneRunCannotTogetherPassTheCap() {
        // CodeRabbit: the cap check only saw settled spend, so two in-flight calls could each pass it.
        RunBudget budget = new RunBudget(1.0, 8);
        budget.reserve("shared", 0.60); // call A, still in flight

        assertThatThrownBy(() -> budget.reserve("shared", 0.60)).isInstanceOf(BudgetExceededException.class);
        budget.settle("shared", 0.60, ModelResponse.Usage.NONE, 0.10); // A finishes, cheaper than its worst case
        budget.reserve("shared", 0.60); // now there is room
        assertThat(budget.totals("shared").orElseThrow().inFlightUsd()).isEqualTo(0.60);
    }

    @Test
    void countingTokensIsAModelCallThatUsesAStepAndIsLogged() {
        // CodeRabbit: /llm/tokens reached the model with no step or ledger entry.
        RunBudget budget = new RunBudget(1.0, 1);
        var gateway = gateway(budget);

        gateway.countTokens("r1", "The cat did something.");

        assertThat(budget.totals("r1").orElseThrow().calls()).isEqualTo(1);
        assertThatThrownBy(() -> gateway.countTokens("r1", "again")).isInstanceOf(StepLimitExceededException.class);
    }

    @Test
    void aRunCanLowerItsLimitsButNeverRaiseThem() {
        RunBudget budget = new RunBudget(0.50, 8);
        budget.open("low", 0.01, 2);
        budget.open("high", 99.0, 99);

        assertThat(budget.totals("low").orElseThrow().budgetUsd()).isEqualTo(0.01);
        assertThat(budget.totals("low").orElseThrow().maxSteps()).isEqualTo(2);
        assertThat(budget.totals("high").orElseThrow().budgetUsd()).isEqualTo(0.50);
        assertThat(budget.totals("high").orElseThrow().maxSteps()).isEqualTo(8);
    }
}
