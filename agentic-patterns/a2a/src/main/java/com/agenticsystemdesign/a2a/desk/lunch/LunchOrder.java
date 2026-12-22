package com.agenticsystemdesign.a2a.desk.lunch;

import java.time.LocalDate;
import java.util.Map;

/** What a customer asked for, from a form with typed fields. An order that breaks these rules is never sent. */
public record LunchOrder(LocalDate date, int guests, int vegans, boolean noNuts) {

    public LunchOrder {
        if (date == null || guests < 1 || guests > 200 || vegans < 0 || vegans > guests) {
            throw new IllegalArgumentException(
                    "an order needs a date, 1 to 200 guests, and at most that many vegans among them");
        }
    }

    void requireFrom(LocalDate today) {
        if (date.isBefore(today)) {
            throw new IllegalArgumentException("the lunch must be today or later, not on " + date);
        }
    }

    /** The JSON the caterer's card documents. */
    Map<String, Object> toMap() {
        return Map.of("date", date.toString(), "guests", guests, "vegans", vegans, "noNuts", noNuts);
    }
}
