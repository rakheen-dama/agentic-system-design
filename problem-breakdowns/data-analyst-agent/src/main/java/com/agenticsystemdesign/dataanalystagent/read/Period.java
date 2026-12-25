package com.agenticsystemdesign.dataanalystagent.read;

import java.time.LocalDate;

/** Both days are included. */
public record Period(LocalDate from, LocalDate to) {

    public Period {
        if (to.isBefore(from)) { // it would add up to £0.00, and look like an answer
            throw new IllegalArgumentException(to + " is before " + from);
        }
    }
}
