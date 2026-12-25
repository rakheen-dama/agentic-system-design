package com.agenticsystemdesign.dataanalystagent.read;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

/** Both days are included. */
public record Period(LocalDate from, LocalDate to) {

    public Period {
        if (to.isBefore(from)) { // it would add up to £0.00, and look like an answer
            throw new IllegalArgumentException(to + " is before " + from);
        }
    }

    public long days() {
        return ChronoUnit.DAYS.between(from, to) + 1;
    }

    /** The days that both have. */
    public Optional<Period> overlap(Period other) {
        LocalDate first = from.isBefore(other.from) ? other.from : from;
        LocalDate last = to.isAfter(other.to) ? other.to : to;
        return last.isBefore(first) ? Optional.empty() : Optional.of(new Period(first, last));
    }
}
