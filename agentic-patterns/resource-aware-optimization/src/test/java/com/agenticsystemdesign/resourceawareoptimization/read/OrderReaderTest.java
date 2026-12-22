package com.agenticsystemdesign.resourceawareoptimization.read;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.agenticsystemdesign.resourceawareoptimization.gateway.ModelException;
import com.agenticsystemdesign.resourceawareoptimization.gateway.ModelGateway;
import com.agenticsystemdesign.resourceawareoptimization.gateway.ModelRequest;
import com.agenticsystemdesign.resourceawareoptimization.gateway.ModelResponse;
import com.agenticsystemdesign.resourceawareoptimization.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.resourceawareoptimization.gateway.Price;
import com.agenticsystemdesign.resourceawareoptimization.gateway.Retry;
import com.agenticsystemdesign.resourceawareoptimization.gateway.ScriptedModel;
import com.agenticsystemdesign.resourceawareoptimization.gateway.TokenEstimator;
import com.agenticsystemdesign.resourceawareoptimization.orders.Order;
import com.agenticsystemdesign.resourceawareoptimization.queue.Policy;
import com.agenticsystemdesign.resourceawareoptimization.queue.QueueRunner;
import com.agenticsystemdesign.resourceawareoptimization.queue.Tiers;
import com.agenticsystemdesign.resourceawareoptimization.read.Attempt.Outcome;
import com.agenticsystemdesign.resourceawareoptimization.run.Run;
import java.time.Duration;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** Step 3: what a tier is told, and what happens when its answer is no use. */
class OrderReaderTest {

    private static final Order ORDER = new Order("Q-03", "The Paper Lantern", "Please send 30 gel pens, 20 ballpoints "
            + "and 12 highlighters. Actually, make that a third fewer gel pens, and put the difference on ballpoints "
            + "instead.", 62, 55_20);
    private static final String RIGHT = """
            {"lines": [{"sku": "PN-GEL", "quantity": 20, "sold_as": "SINGLE"},
                       {"sku": "PN-BAL", "quantity": 30, "sold_as": "SINGLE"},
                       {"sku": "HL-YEL", "quantity": 12, "sold_as": "SINGLE"}]}""";
    private static final String WRONG = RIGHT.replace("30", "47");
    private static final Price PRICE = new Price(0.10, 0.50, 0.01);

    private final ScriptedModel model = new ScriptedModel();
    private final ModelGateway gateway = new ModelGateway(model, PRICE, 8192,
            new Retry(3, Duration.ofMillis(1), Duration.ofMillis(2)));
    private final Tier fast = new Tier(Tier.Id.FAST, gateway, false, 300, 0.0);
    private final Tier think = new Tier(Tier.Id.THINK, gateway, true, 5000, 0.0);

    @Test
    void aTierSeesOnlyTheNoteAndAnUnusableReplyGoesToTheNextTier() {
        model.enqueueReply(WRONG).enqueueReply(RIGHT);
        assertThat(cascade(new Run("wrong", 1.00, 48))).extracting(Attempt::outcome)
                .containsExactly(Outcome.FAILED_CHECK, Outcome.PASSED);
        assertThat(model.received()).extracting(ModelRequest::think).containsExactly(false, true);
        ModelRequest first = model.received().getFirst();
        ModelRequest second = model.received().getLast();
        assertThat(second.messages()).as("the second tier doesn't know that it is the second")
                .isEqualTo(first.messages());
        assertThat(first.messages().getLast().content()).isEqualTo(ORDER.note());
        assertThat(second.toString()).as("neither the form's totals nor the reading that failed")
                .doesNotContain("62", "55.20", "5520", "47");

        Attempt cutOff = assertUnusable(script -> script.enqueue(OrderReaderTest::cutOff),
                "the reply was cut off at 300 tokens");
        assertThat(cutOff.costUsd()).as("300 output tokens, paid for").isGreaterThan(300 * 0.50 / 1_000_000);
        assertUnusable(script -> script.enqueueReply("{\"lines\": [{\"sku\": "), "the reply isn't JSON");
        assertUnusable(script -> script.enqueueFailure(new ModelException(ModelException.Kind.REJECTED,
                "Ollama returned 404: model not found", null)), "Ollama returned 404: model not found");
    }

    private Attempt assertUnusable(Consumer<ScriptedModel> firstReply, String why) {
        firstReply.accept(model);
        model.enqueueReply(RIGHT);
        List<Attempt> attempts = cascade(new Run("unusable", 1.00, 48));
        assertThat(attempts).extracting(Attempt::outcome).containsExactly(Outcome.UNUSABLE, Outcome.PASSED);
        assertThat(attempts.getFirst().reason()).isEqualTo(why);
        return attempts.getFirst();
    }

    @Test
    void aReadingThatWasSentIsPaidForEvenWhenNothingCameBack() {
        model.respondWith(request -> {
            throw new ModelException(ModelException.Kind.RETRYABLE, "no answer from Ollama", null);
        });
        double worstCaseUsd = PRICE.worstCase(TokenEstimator.estimate(OrderPrompt.request(fast, ORDER.note())), 300);

        Run oneTry = new Run("one try", 1.5 * worstCaseUsd, 48);
        Attempt attempt = new OrderReader().read(oneTry, fast, ORDER);
        assertThat(attempt.outcome()).as("the retry was refused, the first try was not").isEqualTo(Outcome.UNUSABLE);
        assertThat(attempt.reason()).isEqualTo("no answer from Ollama");
        assertThat(attempt.costUsd()).isEqualTo(worstCaseUsd);
        assertThat(oneTry.trace().getFirst().data()).as("nobody is billed for a local call")
                .containsEntry("dollars", "shadow");

        assertThat(new OrderReader().read(new Run("no try", 0.5 * worstCaseUsd, 48), fast, ORDER))
                .satisfies(refused -> assertThat(refused.outcome()).isEqualTo(Outcome.NOT_SENT))
                .satisfies(refused -> assertThat(refused.costUsd()).isZero());

        // FAST answers at its second try and gets it wrong, and THINK gets it right at once.
        model.enqueueFailure(new ModelException(ModelException.Kind.RETRYABLE, "busy", null)).enqueueReply(WRONG)
                .enqueueReply(RIGHT);
        Run retried = new Run("retried", 1.00, 48);
        List<Attempt> attempts = cascade(retried);
        assertThat(attempts.getFirst().costUsd()).as("the try that failed is part of the price")
                .isGreaterThan(worstCaseUsd);
        assertThat(attempts.stream().mapToDouble(Attempt::costUsd).sum()).as("the attempts add up to the run")
                .isCloseTo(retried.totals().costUsd(), within(1e-12));
    }

    private List<Attempt> cascade(Run run) {
        return new QueueRunner(new Tiers(List.of(fast, think)), new OrderReader())
                .run(run, List.of(ORDER), Policy.CASCADE).replies().getFirst().attempts();
    }

    /** It ran into its limit, so what it says isn't trusted, even where it looks whole and adds up. */
    private static ModelResponse cutOff(ModelRequest request) {
        return new ModelResponse("scripted", RIGHT, "", List.of(), FinishReason.LENGTH,
                new ModelResponse.Usage(0, request.maxOutputTokens(), 0, 0), 0, -1, 0);
    }
}
