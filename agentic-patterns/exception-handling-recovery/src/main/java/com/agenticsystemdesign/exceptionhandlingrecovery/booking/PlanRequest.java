package com.agenticsystemdesign.exceptionhandlingrecovery.booking;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** @param wishes what the customer typed; only the model reads it */
public record PlanRequest(LocalDate day, int people, String wishes) {

    /** "Saturday 13 March 2027" */
    public String when() {
        return day.format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.UK));
    }
}
