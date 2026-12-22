package com.agenticsystemdesign.resourceawareoptimization.queue;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.resourceawareoptimization.gateway.ModelGateway;
import com.agenticsystemdesign.resourceawareoptimization.gateway.ModelRequest;
import com.agenticsystemdesign.resourceawareoptimization.gateway.ModelResponse;
import com.agenticsystemdesign.resourceawareoptimization.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.resourceawareoptimization.gateway.ModelResponse.Usage;
import com.agenticsystemdesign.resourceawareoptimization.gateway.Price;
import com.agenticsystemdesign.resourceawareoptimization.gateway.Retry;
import com.agenticsystemdesign.resourceawareoptimization.gateway.ScriptedModel;
import com.agenticsystemdesign.resourceawareoptimization.gateway.TokenEstimator;
import com.agenticsystemdesign.resourceawareoptimization.orders.Order;
import com.agenticsystemdesign.resourceawareoptimization.queue.QueueRunner.QueueResult;
import com.agenticsystemdesign.resourceawareoptimization.queue.Reply.Service;
import com.agenticsystemdesign.resourceawareoptimization.read.Attempt;
import com.agenticsystemdesign.resourceawareoptimization.read.OrderPrompt;
import com.agenticsystemdesign.resourceawareoptimization.read.OrderReader;
import com.agenticsystemdesign.resourceawareoptimization.read.Tier;
import com.agenticsystemdesign.resourceawareoptimization.run.Run;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Step 2: the loop order is what keeps an expensive order from leaving the others unread. */
class QueueRunnerTest {

    private static final Price PRICE = new Price(0.10, 0.50, 0.01);
    private static final List<Order> ORDERS = List.of(order("A"), order("B"), order("C"), order("D"));

    private final List<Tier.Id> calls = new ArrayList<>();
    private final Tier fast = tier(Tier.Id.FAST, false, 300);
    private final Tier think = tier(Tier.Id.THINK, true, 5000);

    @Test
    void everyOrderIsReadOnceBeforeAnyIsReadTwice() {
        // Every reading is wrong and as expensive as it can be, and the money is for two THINK and three FAST ones.
        Run run = new Run("queue", 2 * worstCaseUsd(think) + 3.5 * worstCaseUsd(fast), 48);

        QueueResult result = new QueueRunner(new Tiers(List.of(fast, think)), new OrderReader())
                .run(run, ORDERS, Policy.CASCADE);

        assertThat(calls).as("a whole pass, and then the one second reading that is left")
                .containsExactly(Tier.Id.FAST, Tier.Id.FAST, Tier.Id.FAST, Tier.Id.FAST, Tier.Id.THINK);
        assertThat(result.replies()).extracting(reply -> reply.order().id()).containsExactly("A", "B", "C", "D");
        assertThat(result.replies()).extracting(Reply::service)
                .containsExactly(Service.FULL, Service.CHEAP_ONLY, Service.CHEAP_ONLY, Service.CHEAP_ONLY);
        assertThat(result.replies()).allSatisfy(reply -> assertThat(reply.attempts().getFirst().outcome())
                .isEqualTo(Attempt.Outcome.FAILED_CHECK));
        assertThat(result.totals().calls()).as("two gateways, one run that pays for both").isEqualTo(5);
        assertThat(result.totals().costUsd()).isLessThanOrEqualTo(result.totals().budgetUsd());
    }

    /** A tier with a gateway and a model of its own, as it would be with another provider. */
    private Tier tier(Tier.Id id, boolean think, int maxOutputTokens) {
        ScriptedModel model = new ScriptedModel().respondWith(request -> {
            calls.add(id);
            return new ModelResponse("scripted", "{\"lines\": [{\"sku\": \"PN-GEL\", \"quantity\": 1, "
                    + "\"sold_as\": \"SINGLE\"}]}", "", List.of(), FinishReason.STOP,
                    new Usage(0, request.maxOutputTokens(), 0, 0), 0, -1, 0);
        });
        return new Tier(id, new ModelGateway(model, PRICE, 8192, new Retry(1, Duration.ZERO, Duration.ZERO)), think,
                maxOutputTokens, 0.0);
    }

    private static double worstCaseUsd(Tier tier) {
        ModelRequest request = OrderPrompt.request(tier, ORDERS.getFirst().note());
        return PRICE.worstCase(TokenEstimator.estimate(request), tier.maxOutputTokens());
    }

    private static Order order(String id) {
        return new Order(id, "shop", "Two gel pens, please.", 2, 2_40);
    }
}
