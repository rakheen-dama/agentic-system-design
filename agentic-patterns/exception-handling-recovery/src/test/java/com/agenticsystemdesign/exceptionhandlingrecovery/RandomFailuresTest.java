package com.agenticsystemdesign.exceptionhandlingrecovery;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Entry;
import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Entry.State;
import com.agenticsystemdesign.exceptionhandlingrecovery.booking.PlanRequest;
import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Requirement;
import com.agenticsystemdesign.exceptionhandlingrecovery.booking.UndoLedger;
import com.agenticsystemdesign.exceptionhandlingrecovery.plan.PlanView;
import com.agenticsystemdesign.exceptionhandlingrecovery.supplier.Catalogue;
import com.agenticsystemdesign.exceptionhandlingrecovery.supplier.Faults.Kind;
import com.agenticsystemdesign.exceptionhandlingrecovery.supplier.Faults.Operation;
import com.agenticsystemdesign.exceptionhandlingrecovery.supplier.Supplier;
import com.agenticsystemdesign.exceptionhandlingrecovery.support.PlanBench;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

class RandomFailuresTest {

    private static final int PLANS = 300;

    /** Nobody chose these failures to suit the code: whatever comes together, no booking goes unmentioned. */
    @Test
    void whateverFailsTheReportMatchesWhatTheSuppliersHold() {
        Random random = new Random(7);
        int complete = 0;
        int undone = 0;
        int withAPerson = 0;
        try (PlanBench bench = new PlanBench()) {
            for (int i = 0; i < PLANS; i++) {
                bench.reset();
                Map<Requirement, String> needs = randomNeeds(random);
                bench.modelTicks(needs);
                for (Supplier supplier : Catalogue.ALL) {
                    randomFaults(bench, random, supplier.id());
                }
                LocalDate day = LocalDate.of(2027, 3, 13 + 7 * random.nextInt(3));
                int people = 30 + random.nextInt(35);
                PlanView plan = bench.plan(new PlanRequest(day, people, "A day out."));

                Set<String> standing = new HashSet<>();
                bench.book.standing().forEach(line -> standing.add(line.key()));
                int kept = 0;
                for (Entry entry : plan.entries()) {
                    boolean stands = standing.remove(entry.key());
                    String where = "plan " + i + ": " + entry;
                    assertThat(entry.state()).as(where).isNotEqualTo(State.REQUESTED);
                    if (entry.state() != State.NEEDS_A_PERSON) {
                        assertThat(stands).as(where).isEqualTo(entry.state() == State.BOOKED);
                    } else if (!entry.text().equals(UndoLedger.NO_ANSWER)) {
                        assertThat(stands).as(where + ": \"still booked\" must be true").isTrue();
                    }
                    Supplier supplier = Catalogue.supplier(entry.supplier());
                    assertThat(supplier.offers()).as(where).containsAll(Requirement.of(entry.need()).stream()
                            .filter(needs::containsKey).toList());
                    assertThat(supplier.seats()).as(where).isGreaterThanOrEqualTo(people);
                    kept += entry.state() == State.BOOKED ? 1 : 0;
                }
                assertThat(standing).as("bookings that plan " + i + " doesn't know of").isEmpty();
                assertThat(kept).as("plan " + i).isEqualTo(plan.report().booked() ? 3 : 0);
                assertThat(plan.report().lines()).as("one line per entry").filteredOn(line ->
                        line.matches("(Hall|Coach|Lunch): .*")).hasSameSizeAs(plan.entries());
                if (plan.report().headline().startsWith("Nothing is booked")) {
                    assertThat(bench.standing()).as("plan " + i).isEmpty();
                }
                assertThat(plan.report().headline().contains(" to sort ")).as("plan " + i)
                        .isEqualTo(plan.report().needsAPerson() > 0);
                complete += plan.report().booked() ? 1 : 0;
                undone += plan.report().booked() ? 0 : 1;
                withAPerson += plan.report().needsAPerson() > 0 ? 1 : 0;
            }
        }
        assertThat(complete).as("plans that were booked").isGreaterThanOrEqualTo(50);
        assertThat(undone).as("plans that were undone").isGreaterThanOrEqualTo(50);
        assertThat(withAPerson).as("plans with a stuck undo").isGreaterThanOrEqualTo(10);
    }

    private static Map<Requirement, String> randomNeeds(Random random) {
        Map<Requirement, String> needs = new HashMap<>();
        for (Requirement requirement : Requirement.values()) {
            if (random.nextInt(5) == 0) {
                needs.put(requirement, "nothing");
            }
        }
        return needs;
    }

    private static void randomFaults(PlanBench bench, Random random, String supplier) {
        if (random.nextInt(3) == 0) {
            bench.fault(supplier, Operation.BOOK, random.nextBoolean() ? Kind.BUSY : Kind.LOSE_ANSWER,
                    1 + random.nextInt(6));
        }
        if (random.nextInt(3) == 0) {
            Kind[] kinds = {Kind.BUSY, Kind.LOSE_ANSWER, Kind.REFUSE};
            bench.fault(supplier, Operation.CANCEL, kinds[random.nextInt(3)], 1 + random.nextInt(8));
        }
    }
}
