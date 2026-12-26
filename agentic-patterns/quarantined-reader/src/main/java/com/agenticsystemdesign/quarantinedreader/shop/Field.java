package com.agenticsystemdesign.quarantinedreader.shop;

import java.util.Collections;
import java.util.List;

/** One thing about one order that can change. */
public record Field(String order, Of of) {

    public enum Of { DAY, WHEELS, CANCELLED }

    /** "the day of order 214" */
    @Override
    public String toString() {
        return switch (of) {
            case DAY -> "the day of order ";
            case WHEELS -> "the number of wheels of order ";
            case CANCELLED -> "the cancelling of order ";
        } + order;
    }

    /** Two steps for one field, or a cancel beside another step for that order: nobody can say which one counts. */
    public static boolean clash(List<Field> steps) {
        return steps.stream().anyMatch(step -> Collections.frequency(steps, step) > 1 || step.of == Of.CANCELLED
                && steps.stream().filter(other -> other.order.equals(step.order)).count() > 1);
    }
}
