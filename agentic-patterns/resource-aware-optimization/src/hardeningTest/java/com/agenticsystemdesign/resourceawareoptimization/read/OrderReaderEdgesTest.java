package com.agenticsystemdesign.resourceawareoptimization.read;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.resourceawareoptimization.gateway.ModelException;
import com.agenticsystemdesign.resourceawareoptimization.gateway.ModelGateway;
import com.agenticsystemdesign.resourceawareoptimization.gateway.Price;
import com.agenticsystemdesign.resourceawareoptimization.gateway.Retry;
import com.agenticsystemdesign.resourceawareoptimization.gateway.ScriptedModel;
import com.agenticsystemdesign.resourceawareoptimization.orders.Order;
import com.agenticsystemdesign.resourceawareoptimization.run.Run;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class OrderReaderEdgesTest {

    private static final Order ORDER = new Order("Q", "shop", "Two gel pens.", 2, 2_40);

    private final ScriptedModel model = new ScriptedModel();
    private final Tier tier = new Tier(Tier.Id.FAST, new ModelGateway(model, new Price(0.10, 0.50, 0.01), 8192,
            new Retry(3, Duration.ofMillis(1), Duration.ofMillis(2))), false, 300, 0.0);
    private final Run run = new Run("run", 1.00, 48);

    /** Every other failure is a reason to go on with the queue. This one means that nobody is waiting for it. */
    @Test
    void aCancelledCallIsNotTurnedIntoAnAttempt() {
        ModelException cancelled = new ModelException(ModelException.Kind.CANCELLED, "interrupted", null);
        model.enqueueFailure(cancelled);
        assertThatThrownBy(() -> new OrderReader().read(run, tier, ORDER)).isSameAs(cancelled);
    }

    /** Claude doesn't say how long it worked, and the scripted model doesn't either. */
    @Test
    void withoutAModelTimeTheWaitIsReported() {
        assertThat(new OrderReader().read(run, tier, ORDER).modelMs()).isNotNegative();

        model.enqueue(request -> {
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            throw new ModelException(ModelException.Kind.REJECTED, "model not found", null);
        });
        Attempt failed = new OrderReader().read(run, tier, ORDER);
        assertThat(failed.outcome()).isEqualTo(Attempt.Outcome.UNUSABLE);
        assertThat(failed.modelMs()).as("a failed send was waited for too").isGreaterThanOrEqualTo(50);
    }
}
