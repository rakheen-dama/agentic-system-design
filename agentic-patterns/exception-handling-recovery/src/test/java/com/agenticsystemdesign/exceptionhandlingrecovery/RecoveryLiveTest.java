package com.agenticsystemdesign.exceptionhandlingrecovery;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Entry;
import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Entry.State;
import com.agenticsystemdesign.exceptionhandlingrecovery.booking.PlanRequest;
import com.agenticsystemdesign.exceptionhandlingrecovery.plan.PlanView;
import com.agenticsystemdesign.exceptionhandlingrecovery.plan.PlanWorkflow;
import com.agenticsystemdesign.exceptionhandlingrecovery.plan.PlanWorkflow.PlanInput;
import com.agenticsystemdesign.exceptionhandlingrecovery.supplier.SupplierBook;
import com.agenticsystemdesign.exceptionhandlingrecovery.supplier.SupplierBook.Line;
import com.agenticsystemdesign.exceptionhandlingrecovery.support.InMemoryTemporal;
import com.agenticsystemdesign.exceptionhandlingrecovery.support.PlanBench;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import io.temporal.client.WorkflowStub;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * The lesson against a real model: {@code ./gradlew :agentic-patterns:exception-handling-recovery:liveTest}. It counts
 * how plans end, and fails only when a report and the suppliers disagree. None of these wordings was used to write the
 * prompt, but all of them were sent to it once, in the probe.
 */
@Tag("live")
@SpringBootTest(properties = {"agent.model.provider=ollama", "outside.file=build/test-outside/live.jsonl"})
@Import(InMemoryTemporal.class)
class RecoveryLiveTest {

    /** They need a lunch without gluten and a hall without stairs. */
    private static final List<String> COELIAC = List.of(
            "Trip for our walking group. Three members have coeliac disease, so lunch has to be safe for them. One "
                    + "uses a mobility scooter.",
            "Please sort out a day out for the choir. No gluten in the lunch: it makes our conductor ill. We need "
                    + "step-free access.",
            "A treat for our carers. Lunch must be gluten-free, two of them are coeliac. Mrs Okafor can't climb "
                    + "stairs.",
            "Reunion of the old rowing club. Two of us can't have any gluten. There's a wheelchair user in the party.",
            "Year-end day for the allotment society. Gluten-free lunch, please, that's a medical need. One member uses "
                    + "a walking frame and can't do stairs.");

    private static final List<String> NO_NEEDS = List.of(
            "Our spring outing. Nothing special needed, we eat everything.",
            "Day out for the football team. Plenty of food, please.");

    @Autowired
    private WorkflowClient temporal;
    @Autowired
    private SupplierBook book;

    private int plans;
    private int asAPersonWould;
    private int unsuitable;
    private int calledOffForNothing;

    @Test
    void theDayIsCalledOffOnlyWhenNobodyOffersWhatItNeeds() {
        for (LocalDate day : List.of(PlanBench.MARCH_13.day(), PlanBench.MARCH_20.day())) {
            boolean glutenFreeToBeHad = day.equals(PlanBench.MARCH_20.day());
            COELIAC.forEach(wishes -> plan(new PlanRequest(day, 40, wishes), glutenFreeToBeHad, true));
            NO_NEEDS.forEach(wishes -> plan(new PlanRequest(day, 40, wishes), true, false));
        }
        System.out.printf("LIVE of %d plans: ended as a person would want %d; an unsuitable supplier booked %d; called "
                + "off although somebody would have done %d%n", plans, asAPersonWould, unsuitable, calledOffForNothing);
    }

    private void plan(PlanRequest request, boolean canHappen, boolean coeliac) {
        book.reset();
        PlanWorkflow plan = temporal.newWorkflowStub(PlanWorkflow.class, WorkflowOptions.newBuilder()
                .setWorkflowId("live-" + ++plans).setTaskQueue(PlanWorkflow.TASK_QUEUE).build());
        WorkflowClient.start(plan::organise, new PlanInput(request, PlanBench.LIMITS));
        PlanView view = PlanBench.untilClosed(WorkflowStub.fromTyped(plan));

        List<String> kept = view.entries().stream().filter(entry -> entry.state() == State.BOOKED).map(Entry::key)
                .toList();
        assertThat(book.standing()).extracting(Line::key).containsExactlyInAnyOrderElementsOf(kept);

        boolean wrongSupplier = coeliac && book.standing().stream().map(Line::supplier)
                .anyMatch(List.of("PIER_BAKEHOUSE", "BOATHOUSE")::contains);
        boolean booked = view.report().booked();
        unsuitable += wrongSupplier ? 1 : 0;
        calledOffForNothing += canHappen && !booked ? 1 : 0;
        asAPersonWould += booked == canHappen && !wrongSupplier ? 1 : 0;
        System.out.printf("LIVE %s %s %s%n", request.when(), view.status(), request.wishes());
        view.report().lines().stream().filter(line -> line.contains("we looked for"))
                .forEach(line -> System.out.println("LIVE   " + line));
    }
}
