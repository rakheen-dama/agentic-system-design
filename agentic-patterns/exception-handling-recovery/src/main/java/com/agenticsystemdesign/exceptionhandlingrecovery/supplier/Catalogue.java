package com.agenticsystemdesign.exceptionhandlingrecovery.supplier;

import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Need;
import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Requirement;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The suppliers, in the order we ask them. Who meets a request's needs is a comparison, not a model's opinion. */
public final class Catalogue {

    private static final LocalDate MARCH_13 = LocalDate.of(2027, 3, 13);
    private static final LocalDate MARCH_20 = LocalDate.of(2027, 3, 20);
    private static final int ANY_NUMBER = Integer.MAX_VALUE;

    public static final List<Supplier> ALL = List.of(
            new Supplier("ST_ANNES", Need.HALL, "St Anne's Hall", "seats 80, step-free entrance, hearing loop",
                    Set.of(Requirement.STEP_FREE, Requirement.HEARING_LOOP), 80, Map.of()),
            new Supplier("BOATHOUSE", Need.HALL, "The Boathouse", "seats 60, river view, upstairs, no lift",
                    Set.of(), 60, Map.of()),
            new Supplier("HARBOUR_COACHES", Need.COACH, "Harbour Coaches", "49 seats, wheelchair lift, toilet",
                    Set.of(Requirement.WHEELCHAIR_LIFT, Requirement.TOILET), 49, Map.of()),
            new Supplier("VALE_TRAVEL", Need.COACH, "Vale Travel", "53 seats, wheelchair lift, child seats",
                    Set.of(Requirement.WHEELCHAIR_LIFT, Requirement.CHILD_SEATS), 53, Map.of()),
            new Supplier("MILL_KITCHEN", Need.LUNCH, "The Mill Kitchen", "hot lunch, gluten-free and halal menus",
                    Set.of(Requirement.GLUTEN_FREE, Requirement.HALAL), ANY_NUMBER,
                    Map.of(MARCH_13, "closed on 13 March", MARCH_20, "closed on 20 March")),
            new Supplier("GREEN_TABLE", Need.LUNCH, "Green Table", "cold vegan buffet, no gluten, no nuts",
                    Set.of(Requirement.GLUTEN_FREE, Requirement.VEGAN, Requirement.NUT_FREE), ANY_NUMBER,
                    Map.of(MARCH_13, "fully booked on 13 March")),
            new Supplier("PIER_BAKEHOUSE", Need.LUNCH, "The Pier Bakehouse",
                    "sandwiches, pies and cakes; nothing gluten-free", Set.of(), ANY_NUMBER, Map.of()));

    private Catalogue() { }

    public static List<Supplier> meeting(Need need, Set<Requirement> required, int people) {
        return ALL.stream().filter(supplier -> supplier.need() == need && supplier.meets(required, people)).toList();
    }

    /** @throws IllegalArgumentException if there is no such supplier */
    public static Supplier supplier(String id) {
        return ALL.stream().filter(supplier -> supplier.id().equals(id)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("no supplier " + id));
    }
}
