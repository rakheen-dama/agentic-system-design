package com.agenticsystemdesign.exceptionhandlingrecovery;

import static com.agenticsystemdesign.exceptionhandlingrecovery.support.PlanBench.MARCH_13;
import static com.agenticsystemdesign.exceptionhandlingrecovery.support.PlanBench.MARCH_20;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Answer;
import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Answer.Fate;
import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Entry;
import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Entry.State;
import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Need;
import com.agenticsystemdesign.exceptionhandlingrecovery.booking.UndoLedger;
import com.agenticsystemdesign.exceptionhandlingrecovery.plan.PlanView;
import com.agenticsystemdesign.exceptionhandlingrecovery.supplier.Faults.Kind;
import com.agenticsystemdesign.exceptionhandlingrecovery.supplier.Faults.Operation;
import com.agenticsystemdesign.exceptionhandlingrecovery.support.PlanBench;
import io.temporal.client.WorkflowStub;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The lesson, step by step. Every step looks at what the suppliers hold, not only at what the customer is told. */
class RecoveryTest {

    private static final String HARBOUR = "HARBOUR_COACHES";

    private final PlanBench bench = new PlanBench();

    @AfterEach
    void close() {
        bench.close();
    }

    @Test
    void theSameLostAnswerLeavesACoachBehindWithoutThePatternAndNothingWithIt() {
        // Without: the coach firm books, its answer gets lost, and nobody has written down that there may be a coach.
        bench.fault(HARBOUR, Operation.BOOK, Kind.LOSE_ANSWER, 1);
        bench.naive(MARCH_13);
        assertThat(bench.standing()).containsExactly(HARBOUR);
        assertThat(bench.questions().getLast()).as("the model is told everything the code knows").contains("""
                What happened:
                - Hall: St Anne's Hall is booked.
                - Coach: Harbour Coaches didn't answer; the request timed out.
                - Coach: Vale Travel is booked.
                - Lunch: The Mill Kitchen said no: closed on 13 March.
                - Lunch: Green Table said no: fully booked on 13 March.
                - Lunch: nothing that is left suits the request.
                - Vale Travel: cancelled.
                - St Anne's Hall: cancelled.

                Write the reply to the customer in two or three short sentences. Begin with what is booked for them \
                now, if anything. Say only what is true.""");

        // With: the same request, the same accident.
        bench.reset();
        bench.fault(HARBOUR, Operation.BOOK, Kind.LOSE_ANSWER, 1);
        PlanView plan = bench.plan(MARCH_13);
        assertThat(bench.standing()).isEmpty();
        assertThat(plan.status()).isEqualTo("NOTHING_SUITS");
        assertThat(plan.report().headline()).isEqualTo("Nothing is booked for Saturday 13 March 2027.");

        // And when the coach firm never says another word, so that a second one was booked beside it.
        bench.reset();
        bench.fault(HARBOUR, Operation.BOOK, Kind.LOSE_ANSWER, 99);
        plan = bench.plan(MARCH_13);
        assertThat(bench.standing()).isEmpty();
        assertThat(bench.changes()).as("undone last first").endsWith("CANCELLED VALE_TRAVEL", "CANCELLED " + HARBOUR,
                "CANCELLED ST_ANNES");
        assertThat(plan.report().booked()).isFalse();
        assertThat(plan.report().lines()).containsExactly(
                "Nobody who offers what the lunch needs could take you.",
                "For the hall we looked for: step-free access (\"One of us uses a wheelchair\").",
                "Not asked: The Boathouse (seats 60, river view, upstairs, no lift).",
                "For the coach we looked for: a wheelchair lift (\"uses a wheelchair\").",
                "For the lunch we looked for: gluten-free food (\"two are coeliac, so lunch has to be gluten-free\").",
                "Not asked: The Pier Bakehouse (sandwiches, pies and cakes; nothing gluten-free).",
                "Hall: St Anne's Hall was booked and is cancelled.",
                "Coach: Harbour Coaches was booked and is cancelled.",
                "Coach: Vale Travel was booked and is cancelled.",
                "Lunch: The Mill Kitchen said no: closed on 13 March.",
                "Lunch: Green Table said no: fully booked on 13 March.");
    }

    @Test
    void noAnswerIsAskedAgainUnderTheSameKeyAndNeverLeavesTwoCoaches() {
        bench.fault(HARBOUR, Operation.BOOK, Kind.LOSE_ANSWER, 1);
        PlanView plan = bench.plan(MARCH_20);
        assertThat(plan.status()).isEqualTo("COMPLETE");
        Entry coach = entry(plan, HARBOUR);
        assertThat(bench.faults.requests(Operation.BOOK, coach.key())).as("asked twice, one key").isEqualTo(2);
        assertThat(coach.reference()).as("the first answer, once more").isEqualTo("B-0002");
        assertThat(bench.standing()).containsExactly("ST_ANNES", HARBOUR, "GREEN_TABLE");
        assertThat(plan.report().lines()).contains(
                "Coach: Harbour Coaches is booked, reference B-0002 (49 seats, wheelchair lift, toilet).");

        // Silent for good: the day is saved by the next supplier, and the silent one is undone all the same.
        bench.reset();
        bench.fault(HARBOUR, Operation.BOOK, Kind.LOSE_ANSWER, 99);
        plan = bench.plan(MARCH_20);
        assertThat(plan.status()).isEqualTo("COMPLETE");
        assertThat(bench.faults.requests(Operation.BOOK, entry(plan, HARBOUR).key())).isEqualTo(4);
        assertThat(entry(plan, HARBOUR).state()).isEqualTo(State.CANCELLED);
        assertThat(bench.standing()).containsExactly("ST_ANNES", "VALE_TRAVEL", "GREEN_TABLE");
        assertThat(bench.model.received()).as("one question per need, whatever goes wrong").hasSize(3);

        // Both coach firms silent for good: the day is off, and nobody said no.
        bench.reset();
        bench.fault(HARBOUR, Operation.BOOK, Kind.LOSE_ANSWER, 99);
        bench.fault("VALE_TRAVEL", Operation.BOOK, Kind.BUSY, 99);
        plan = bench.plan(MARCH_20);
        assertThat(plan.status()).isEqualTo("NOTHING_SUITS");
        assertThat(bench.standing()).isEmpty();
        assertThat(plan.report().lines())
                .contains("Nobody who offers what the coach needs confirmed a booking in time.")
                .doesNotContain("Nobody who offers what the coach needs could take you.");

        // Not only because the plan stops asking: the ledger has no room for a second coach.
        UndoLedger ledger = new UndoLedger("plan");
        ledger.answered(ledger.register(Need.COACH, HARBOUR).key(), new Answer(Fate.BOOKED, "B-0001", ""));
        assertThatIllegalStateException().isThrownBy(() -> ledger.register(Need.COACH, "VALE_TRAVEL"));
    }

    @Test
    void aRequestThatArrivesAfterThePlanWasCalledOffBooksNothing() throws InterruptedException {
        CountDownLatch onItsWay = new CountDownLatch(1);
        CountDownLatch letGo = new CountDownLatch(1);
        CountDownLatch landed = new CountDownLatch(1);
        bench.aroundBook = (supplier, call) -> {
            if (!supplier.equals(HARBOUR)) {
                return call.get();
            }
            onItsWay.countDown();
            awaitQuietly(letGo);
            try {
                return call.get();
            } finally {
                landed.countDown();
            }
        };
        WorkflowStub open = bench.start(MARCH_20, PlanBench.LIMITS);
        assertThat(onItsWay.await(20, TimeUnit.SECONDS)).isTrue();
        open.cancel();
        PlanView plan = PlanBench.untilClosed(open); // the undo has overtaken the booking
        assertThat(plan.status()).isEqualTo("CALLED_OFF");
        assertThat(entry(plan, HARBOUR).state()).isEqualTo(State.NOTHING_THERE);
        assertThat(plan.entries()).extracting(Entry::supplier).as("a call-off stops the booking")
                .containsExactly("ST_ANNES", HARBOUR);
        assertThat(plan.report().lines()).contains("You called it off.",
                "Coach: Harbour Coaches didn't answer. The request is cancelled, and nothing is booked there.");

        letGo.countDown();
        assertThat(landed.await(20, TimeUnit.SECONDS)).isTrue();
        assertThat(bench.faults.requests(Operation.BOOK, entry(plan, HARBOUR).key())).as("it did arrive").isEqualTo(1);
        assertThat(bench.standing()).isEmpty();

        // The last moment for calling a plan off: it has everything, and only a silent entry is being undone.
        bench.reset();
        bench.aroundBook = (supplier, call) -> call.get();
        bench.fault(HARBOUR, Operation.BOOK, Kind.BUSY, 99);
        AtomicReference<WorkflowStub> second = new AtomicReference<>();
        CountDownLatch started = new CountDownLatch(1);
        bench.aroundCancel = (supplier, call) -> {
            if (supplier.equals(HARBOUR)) {
                awaitQuietly(started);
                assertThat(bench.standing()).containsExactly("ST_ANNES", "VALE_TRAVEL", "GREEN_TABLE");
                second.get().cancel();
            }
            return call.get();
        };
        second.set(bench.start(MARCH_20, PlanBench.LIMITS));
        started.countDown();
        plan = PlanBench.untilClosed(second.get());
        assertThat(bench.standing()).isEmpty();
        assertThat(plan.status()).isEqualTo("CALLED_OFF");
        assertThat(plan.report().headline()).isEqualTo("Nothing is booked for Saturday 20 March 2027.");
        assertThat(plan.report().lines()).contains("You called it off.");
    }

    @Test
    void anUndoThatCannotBeDoneIsNamedAndTheOthersGoOn() {
        bench.fault(HARBOUR, Operation.CANCEL, Kind.REFUSE, 99);
        PlanView plan = bench.plan(MARCH_13);
        assertThat(bench.standing()).as("the hall is undone after the coach could not be").containsExactly(HARBOUR);
        assertThat(bench.faults.requests(Operation.CANCEL, entry(plan, HARBOUR).key())).as("a no is an answer")
                .isEqualTo(1);
        assertThat(plan.report().booked()).isFalse();
        assertThat(plan.report().needsAPerson()).isEqualTo(1);
        assertThat(plan.report().headline()).isEqualTo(
                "Your day out on Saturday 13 March 2027 is off. 1 booking needs a person to sort it out.");
        assertThat(plan.report().lines()).contains("Coach: Harbour Coaches is still booked, reference B-0002: "
                + "\"we don't cancel within 14 days\".", "Hall: St Anne's Hall was booked and is cancelled.");

        bench.reset();
        bench.fault(HARBOUR, Operation.CANCEL, Kind.BUSY, 99);
        plan = bench.plan(MARCH_13);
        String key = entry(plan, HARBOUR).key();
        assertThat(bench.standing()).containsExactly(HARBOUR);
        assertThat(bench.faults.requests(Operation.CANCEL, key)).as("silence is asked again, up to a limit")
                .isEqualTo(6);
        assertThat(plan.report().needsAPerson()).isEqualTo(1);
        assertThat(plan.report().lines()).contains("Coach: Harbour Coaches may still be booked, reference B-0002; "
                + "it didn't answer the cancellation. Quote request " + key + ".");
    }

    private static Entry entry(PlanView plan, String supplier) {
        List<Entry> entries = plan.entries().stream().filter(entry -> entry.supplier().equals(supplier)).toList();
        assertThat(entries).as("requests to " + supplier).hasSize(1);
        return entries.getFirst();
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            assertThat(latch.await(30, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
