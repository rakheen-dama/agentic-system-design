package com.agenticsystemdesign.parallelization.review;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.parallelization.ScriptedApp;
import com.agenticsystemdesign.parallelization.fanout.BranchFailures;
import com.agenticsystemdesign.parallelization.fanout.Coverage;
import com.agenticsystemdesign.parallelization.fanout.FanOut;
import com.agenticsystemdesign.parallelization.fanout.Limits;
import com.agenticsystemdesign.parallelization.gateway.ModelException;
import com.agenticsystemdesign.parallelization.gateway.ModelException.Kind;
import com.agenticsystemdesign.parallelization.gateway.ModelGateway;
import com.agenticsystemdesign.parallelization.gateway.Price;
import com.agenticsystemdesign.parallelization.gateway.Retry;
import com.agenticsystemdesign.parallelization.gateway.ScriptedModel;
import com.agenticsystemdesign.parallelization.gateway.TokenEstimator;
import com.agenticsystemdesign.parallelization.run.Run;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import tools.jackson.databind.json.JsonMapper;

@Timeout(20)
class SharedBudgetTest {

    private static final Price PRICE = new Price(0.10, 0.50, 0.01);

    private final Contract contract = SectionSplitter.split(Fixtures.contractText());
    private final SectionReviewer reviewer = new SectionReviewer(JsonMapper.builder().build());
    private final ReviewService reviews = new ReviewService(contract, reviewer,
            new FanOut(BranchFailures::classify), new ReviewAggregator(3));

    @Test
    void fiveBranchesCannotSpendMoreThanTheBudgetTheyShare() {
        List<Double> worstCases = contract.sections().stream()
                .map(section -> reviewer.request(contract.preamble(), section))
                .map(request -> PRICE.worstCase(TokenEstimator.estimate(request), request.maxOutputTokens()))
                .sorted().toList();
        double budget = 2.5 * worstCases.getLast();
        assertThat(worstCases.get(0) + worstCases.get(1) + worstCases.get(2)).as("no three calls fit")
                .isGreaterThan(budget);

        Run run = new Run("shared", budget, 12);
        List<Run.Totals> seen = new CopyOnWriteArrayList<>();
        ScriptedModel model = new ScriptedModel().respondWith(request -> {
            while (refused(run) < 3) { // holds its reservation, so nothing is spent when the others are refused
                seen.add(run.totals());
                pause();
            }
            return ScriptedApp.reviewed(request);
        });
        ModelGateway gateway = new ModelGateway(model, PRICE, 8192,
                new Retry(1, Duration.ofMillis(1), Duration.ofMillis(1)));

        ReviewService.Review review = reviews.review(gateway, run,
                new Limits(5, Duration.ofSeconds(5), Duration.ofSeconds(10)));
        seen.add(run.totals());

        assertThat(model.received()).as("calls that reached the model").hasSize(2);
        assertThat(seen).allSatisfy(totals ->
                assertThat(totals.costUsd() + totals.inFlightUsd()).isLessThanOrEqualTo(budget));

        assertThat(review.timing().branches()).as("a refused call took no time").hasSize(2);

        // A refused section is a gap like any other, and two of five sections are no basis for a verdict.
        assertThat(review.answer().status()).isEqualTo(Coverage.Level.INSUFFICIENT);
        assertThat(review.answer().gaps()).hasSize(3)
                .allSatisfy(gap -> assertThat(gap.reason())
                        .isEqualTo("not sent: the run's budget limit refused the call"));
        assertThat(review.answer().text()).startsWith("NO VERDICT: only 2 of 5 sections reviewed")
                .doesNotContainIgnoringCase("no issues");
    }

    private static long refused(Run run) {
        return run.trace().stream().filter(event -> "BUDGET".equals(event.data().get("limit"))).count();
    }

    private static void pause() {
        try {
            Thread.sleep(5);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ModelException(Kind.CANCELLED, "interrupted", e);
        }
    }
}
