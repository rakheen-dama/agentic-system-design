package com.agenticsystemdesign.exceptionhandlingrecovery;

import static com.agenticsystemdesign.exceptionhandlingrecovery.support.PlanBench.LIMITS;
import static com.agenticsystemdesign.exceptionhandlingrecovery.support.PlanBench.MARCH_13;
import static com.agenticsystemdesign.exceptionhandlingrecovery.support.PlanBench.MARCH_20;
import static com.agenticsystemdesign.exceptionhandlingrecovery.support.PlanBench.NEEDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Entry;
import com.agenticsystemdesign.exceptionhandlingrecovery.booking.PlanRequest;
import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Requirement;
import com.agenticsystemdesign.exceptionhandlingrecovery.gateway.ModelException;
import com.agenticsystemdesign.exceptionhandlingrecovery.gateway.ModelRequest;
import com.agenticsystemdesign.exceptionhandlingrecovery.gateway.ModelResponse;
import com.agenticsystemdesign.exceptionhandlingrecovery.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.exceptionhandlingrecovery.gateway.ScriptedModel;
import com.agenticsystemdesign.exceptionhandlingrecovery.plan.PlanView;
import com.agenticsystemdesign.exceptionhandlingrecovery.plan.Spend;
import com.agenticsystemdesign.exceptionhandlingrecovery.supplier.Catalogue;
import com.agenticsystemdesign.exceptionhandlingrecovery.support.PlanBench;
import io.temporal.client.WorkflowStub;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The model's part: it reads the request, and that is all it does. */
class OrganiserTest {

    private final PlanBench bench = new PlanBench();

    @AfterEach
    void close() {
        bench.close();
    }

    @Test
    void theModelReadsTheRequestAndIsNotNeededToCleanUp() {
        theModelTicksNeedsAndCodePicksTheSupplier();
        theReportShowsWhatWasReadAndWhatNobodyLookedFor();
        withoutTheModelThePlanIsUndoneAndNothingMoreIsAsked();
        aWorkerThatGoesDownIsNoOutage();
    }

    private void theModelTicksNeedsAndCodePicksTheSupplier() {
        PlanView plan = bench.plan(MARCH_20);
        assertThat(plan.entries()).extracting(Entry::supplier).as("the Mill says no, the bakehouse is never asked")
                .containsExactly("ST_ANNES", "HARBOUR_COACHES", "MILL_KITCHEN", "GREEN_TABLE");
        assertThat(bench.standing()).containsExactly("ST_ANNES", "HARBOUR_COACHES", "GREEN_TABLE");

        assertThat(bench.model.received()).as("the Mill's no is not a question for the model").hasSize(3);
        assertThat(bench.questions()).allSatisfy(question -> assertThat(question).as("no supplier, no failure")
                .doesNotContain(Catalogue.ALL.stream().map(supplier -> supplier.name()).toList())
                .doesNotContain("said no", "closed"));
        ModelRequest lunch = bench.model.received().getLast();
        assertThat(lunch.messages().getFirst().content()).as("the system message, as probed").isEqualTo("You help "
                + "Hartwell Days Out plan days out. Every day out needs a hall, a coach and a lunch. You read what a "
                + "request needs; our system finds the suppliers and makes the bookings.");
        assertThat(lunch.think()).as("thinking off, as probed").isFalse();
        assertThat(lunch.temperature()).isEqualTo(0.0);
        assertThat(lunch.maxOutputTokens()).isEqualTo(300);
        assertThat(lunch.responseSchema().path("required")).extracting(item -> item.stringValue())
                .containsExactly("GLUTEN_FREE", "VEGAN", "NUT_FREE", "HALAL");
        assertThat(lunch.responseSchema().path("properties").propertyNames())
                .containsExactly("GLUTEN_FREE", "VEGAN", "NUT_FREE", "HALAL");
        assertThat(bench.questions().getLast()).as("word for word as it was probed").isEqualTo("""
                The request: Saturday 20 March 2027, 40 people. "Our spring outing. One of us uses a wheelchair, and \
                two are coeliac, so lunch has to be gluten-free."

                What does this request need from the lunch? Go through this list:
                - GLUTEN_FREE: for people who can't have gluten
                - VEGAN: for people who eat nothing from animals
                - NUT_FREE: for people with a nut allergy
                - HALAL: for people who eat halal

                For each one:
                - "says": the words in the request that ask for it, or "nothing".
                - "needed": true only if the request asks for it or somebody in the group can't do without it.
                Answer with JSON only: {"GLUTEN_FREE": {"says": "...", "needed": true or false}, \
                "VEGAN": {"says": "...", "needed": true or false}, \
                "NUT_FREE": {"says": "...", "needed": true or false}, \
                "HALAL": {"says": "...", "needed": true or false}}""");
    }

    private void theReportShowsWhatWasReadAndWhatNobodyLookedFor() {
        bench.reset();
        bench.modelTicks(Map.of(Requirement.STEP_FREE, "'one of us USES a wheelchair'",
                Requirement.GLUTEN_FREE, "everybody here hates bread"));
        assertThat(bench.plan(MARCH_20).report().lines())
                .contains("For the hall we looked for: step-free access (\"One of us uses a wheelchair\").",
                        "For the coach we looked for nothing special.")
                .as("words that aren't in the request are not put in the customer's mouth")
                .contains("For the lunch we looked for: gluten-free food.");

        bench.reset();
        bench.modelTicks(Map.of());
        PlanView plan = bench.plan(new PlanRequest(MARCH_20.day(), 40, "My son is allergic to sesame."));
        assertThat(plan.report().headline()).isEqualTo("Your day out on Saturday 20 March 2027 is booked.");
        assertThat(plan.report().lines().getFirst()).as("a need off our list is not booked over in silence")
                .isEqualTo("We can only look for: step-free access, a hearing loop, a wheelchair lift, a toilet on the "
                        + "coach, child seats, gluten-free food, vegan food, nut-free food, halal food. If you need "
                        + "anything else, such as food without another allergen, nobody has checked it: please tell "
                        + "us.");
    }

    private void withoutTheModelThePlanIsUndoneAndNothingMoreIsAsked() {
        Function<ModelRequest, ModelResponse> outage = request -> {
            throw new ModelException(ModelException.Kind.RETRYABLE, "down", null);
        };
        Function<ModelRequest, ModelResponse> cutOff = request -> {
            ModelResponse whole = PlanBench.ticks(request, NEEDS);
            return new ModelResponse(whole.model(), whole.content(), "", List.of(), FinishReason.LENGTH, whole.usage(),
                    0, -1, 0);
        };
        Function<ModelRequest, ModelResponse> itemMissing = request -> ScriptedModel.reply(
                "{\"GLUTEN_FREE\": {\"says\": \"nothing\", \"needed\": false}}");
        Function<ModelRequest, ModelResponse> saysMissing = request -> ScriptedModel.reply(
                PlanBench.ticks(request, NEEDS).content().replace("\"says\": \"two are coeliac, so lunch has to be gluten-free\", ", ""));
        assertUndone(LIMITS, List.of(outage, outage, outage), 5); // the gateway's three tries
        assertUndone(LIMITS, List.of(cutOff), 3);
        assertUndone(LIMITS, List.of(itemMissing), 3);
        assertUndone(LIMITS, List.of(saysMissing), 3);
        assertUndone(new Spend.Limits(0.02, 2, 0.001, 1), List.of(), 2);
        assertUndone(new Spend.Limits(0.0002, 12, 0.001, 3), List.of(), 1);
    }

    /** The hall and the coach are booked; then the model fails in this way. */
    private void assertUndone(Spend.Limits limits, List<Function<ModelRequest, ModelResponse>> lunch, int calls) {
        bench.reset();
        if (!lunch.isEmpty()) {
            bench.model.enqueue(request -> PlanBench.ticks(request, NEEDS))
                    .enqueue(request -> PlanBench.ticks(request, NEEDS));
            lunch.forEach(bench.model::enqueue);
        }
        PlanView plan = PlanBench.untilClosed(bench.start(MARCH_20, limits));
        assertThat(plan.status()).isEqualTo("ASSISTANT_UNAVAILABLE");
        assertThat(bench.changes()).as("something was booked").contains("BOOKED ST_ANNES");
        assertThat(bench.standing()).isEmpty();
        assertThat(bench.model.received()).hasSize(calls);
        assertThat(plan.calls()).isEqualTo(calls);
        assertThat(plan.costUsd()).isLessThanOrEqualTo(limits.planUsd());
        assertThat(plan.report().lines()).contains("Our assistant couldn't work out what you need.",
                "Hall: St Anne's Hall was booked and is cancelled.")
                .as("nobody read what the lunch needs").noneMatch(line -> line.startsWith("For the lunch"));
    }

    private void aWorkerThatGoesDownIsNoOutage() {
        bench.reset();
        double undisturbed = bench.plan(MARCH_20).costUsd();
        bench.reset();
        bench.model.enqueueFailure(new ModelException(ModelException.Kind.CANCELLED, "interrupted",
                new IllegalStateException("http://user:password@ollama")));
        WorkflowStub started = bench.start(MARCH_20, LIMITS);
        PlanView plan = PlanBench.untilClosed(started);
        assertThat(plan.status()).as("the question is asked once more").isEqualTo("COMPLETE");
        assertThat(plan.calls()).as("nobody reported the first try, so its whole slice is charged")
                .isEqualTo(3 + LIMITS.turnCalls());
        assertThat(plan.costUsd()).isCloseTo(undisturbed + LIMITS.turnUsd(), within(1e-9));
        assertThat(plan.trace()).hasSize(3);
        assertThat(bench.history(started)).as("a failure leaves its message, and nothing from deeper down")
                .contains("interrupted").doesNotContain("password");
    }
}
