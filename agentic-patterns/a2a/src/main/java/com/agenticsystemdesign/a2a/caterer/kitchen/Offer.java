package com.agenticsystemdesign.a2a.caterer.kitchen;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** What the kitchen will cook, and the reference of the place it holds. Always the truth: swaps are in it. */
public record Offer(String hold, LocalDate date, int guests, List<Line> lines) {

    public record Line(Course course, Dish dish, int portions) { }

    /** The JSON the card documents. */
    public Map<String, Object> toMap() {
        return Map.of("date", date.toString(), "guests", guests, "hold", hold, "lines", lines.stream()
                .map(line -> Map.of("course", line.course().word(), "dish", line.dish().name(), "portions",
                        line.portions(), "vegan", line.dish().vegan(), "contains", line.dish().contains()))
                .toList());
    }
}
