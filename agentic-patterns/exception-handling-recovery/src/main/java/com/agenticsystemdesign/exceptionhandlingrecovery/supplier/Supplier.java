package com.agenticsystemdesign.exceptionhandlingrecovery.supplier;

import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Need;
import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Requirement;
import java.time.LocalDate;
import java.util.Map;
import java.util.Set;

/**
 * A company we can book.
 *
 * @param description as the report shows it
 * @param seats       the most people it can take
 * @param saysNoOn    the days it refuses, with its words. We only learn this by asking
 */
public record Supplier(String id, Need need, String name, String description, Set<Requirement> offers, int seats,
                       Map<LocalDate, String> saysNoOn) {

    boolean meets(Set<Requirement> required, int people) {
        return offers.containsAll(required) && people <= seats;
    }
}
