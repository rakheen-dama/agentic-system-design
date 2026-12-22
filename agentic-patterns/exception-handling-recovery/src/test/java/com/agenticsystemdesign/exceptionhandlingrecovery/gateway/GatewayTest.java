package com.agenticsystemdesign.exceptionhandlingrecovery.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.within;

import com.agenticsystemdesign.exceptionhandlingrecovery.gateway.ModelException.Kind;
import com.agenticsystemdesign.exceptionhandlingrecovery.run.LimitException;
import com.agenticsystemdesign.exceptionhandlingrecovery.run.LimitException.Limit;
import com.agenticsystemdesign.exceptionhandlingrecovery.run.Run;
import com.agenticsystemdesign.exceptionhandlingrecovery.run.TraceEvent;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/** What the gateway and the run guarantee about every model call, whatever the model does. */
class GatewayTest {

    private static final int WINDOW = 1_000;
    private static final Price PRICE = new Price(0.10, 0.50, 0.01);
    private static final ModelRequest REQUEST = request(100);
    private static final double WORST_CASE = PRICE.worstCase(TokenEstimator.estimate(REQUEST), 100);

    private final ScriptedModel model = new ScriptedModel();
    private final ModelGateway gateway = new ModelGateway(model, PRICE, WINDOW,
            new Retry(3, Duration.ofMillis(1), Duration.ofMillis(2)));

    @Test
    void aCallIsSentOnlyWhenItsWorstCaseFitsTheRun() {
        Run oneCallOfMoney = new Run("money", WORST_CASE, 8);
        gateway.complete(oneCallOfMoney, REQUEST);
        assertRefused(oneCallOfMoney, REQUEST, Limit.BUDGET);

        Run oneStep = new Run("steps", 1.00, 1);
        gateway.complete(oneStep, REQUEST);
        assertRefused(oneStep, REQUEST, Limit.STEPS);

        Run fresh = new Run("window", 1.00, 8);
        assertRefused(fresh, request(WINDOW), Limit.CONTEXT);
    }

    private void assertRefused(Run run, ModelRequest request, Limit limit) {
        int sent = model.received().size();
        Run.Totals before = run.totals();
        int events = run.trace().size();

        assertThatThrownBy(() -> gateway.complete(run, request))
                .isInstanceOfSatisfying(LimitException.class, e -> assertThat(e.limit()).isEqualTo(limit));

        assertThat(model.received()).as("calls that reached the model").hasSize(sent);
        assertThat(run.totals()).as("a refused call is no step and costs nothing").isEqualTo(before);
        assertThat(run.trace()).hasSize(events + 1);
        assertThat(run.trace().getLast().kind()).isEqualTo("MODEL_CALL");
        assertThat(run.trace().getLast().data()).containsEntry("outcome", "REFUSED")
                .containsEntry("limit", limit.name());
    }

    @Test
    void aFailingModelIsRetriedAndEveryAttemptIsPaidFor() {
        model.enqueueFailure(failure(Kind.RETRYABLE)).enqueueFailure(failure(Kind.RETRYABLE)).enqueueReply("Hello");
        Run run = new Run("outage", 1.00, 8);

        ModelResponse reply = gateway.complete(run, REQUEST);

        assertThat(reply.content()).isEqualTo("Hello");
        assertThat(outcomes(run)).containsExactly("RETRYABLE", "RETRYABLE", "OK");
        assertThat(run.totals().calls()).isEqualTo(3);
        assertThat(run.totals().costUsd()).as("a failed attempt is charged its worst case")
                .isCloseTo(2 * WORST_CASE + reply.costUsd(), within(1e-12));
        assertThat(run.totals().inFlightUsd()).isCloseTo(0, within(1e-12));

        for (Kind kind : List.of(Kind.REJECTED, Kind.MALFORMED_TOOL_CALL, Kind.CANCELLED)) {
            model.enqueueFailure(failure(kind));
            Run once = new Run("once", 1.00, 8);
            assertThatThrownBy(() -> gateway.complete(once, REQUEST)).isInstanceOfSatisfying(ModelException.class,
                    e -> assertThat(e.kind()).isEqualTo(kind));
            assertThat(outcomes(once)).as("not worth a retry").containsExactly(kind.name());
            assertThat(once.totals().costUsd()).isEqualTo(WORST_CASE);
        }

        // Whoever waits for the answer gives up during the back-off: the gateway stops instead of trying again.
        ModelException outage = failure(Kind.RETRYABLE);
        model.enqueue(request -> {
            Thread.currentThread().interrupt();
            throw outage;
        });
        Run abandoned = new Run("abandoned", 1.00, 8);
        Throwable thrown = catchThrowable(() -> gateway.complete(abandoned, REQUEST));
        boolean stillInterrupted = Thread.interrupted(); // also clears the flag for the next test
        assertThat(thrown).hasCause(outage).isInstanceOfSatisfying(ModelException.class,
                e -> assertThat(e.kind()).isEqualTo(Kind.CANCELLED));
        assertThat(stillInterrupted).as("the caller can still see the interrupt").isTrue();
        assertThat(outcomes(abandoned)).containsExactly("RETRYABLE");
    }

    @Test
    void aModelThatStaysDownIsAnOutageEvenWhenTheRunCannotAffordAnotherTry() {
        model.respondWith(request -> {
            throw failure(Kind.RETRYABLE);
        });

        Run patient = new Run("patient", 1.00, 8);
        assertThatThrownBy(() -> gateway.complete(patient, REQUEST)).isInstanceOf(ModelException.class);
        assertThat(outcomes(patient)).as("three attempts, then it gives up")
                .containsExactly("RETRYABLE", "RETRYABLE", "RETRYABLE");

        Run poor = new Run("poor", 1.5 * WORST_CASE, 8);
        assertThatThrownBy(() -> gateway.complete(poor, REQUEST))
                .isInstanceOfSatisfying(ModelException.class, e -> assertThat(e.getSuppressed()).singleElement()
                        .isInstanceOf(LimitException.class));
        assertThat(outcomes(poor)).containsExactly("RETRYABLE", "REFUSED");
    }

    private static List<Object> outcomes(Run run) {
        return run.trace().stream().map(TraceEvent::data).map(data -> data.get("outcome")).toList();
    }

    private static ModelException failure(Kind kind) {
        return new ModelException(kind, "scripted failure", null);
    }

    private static ModelRequest request(int maxOutputTokens) {
        return new ModelRequest("test", List.of(Message.user("Say hello.")), List.of(), maxOutputTokens, false, null,
                null);
    }
}
