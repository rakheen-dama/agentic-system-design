package com.agenticsystemdesign.quarantinedreader.shop;

import java.time.LocalDate;

/** A new value for one field of one order. There is no change for a bank account, so no model can propose one. */
public sealed interface Change {

    record NewDay(String order, LocalDate day) implements Change { }

    record NewWheels(String order, int wheels) implements Change { }

    record Cancel(String order) implements Change { }

    String order();

    default Field field() {
        return new Field(order(), switch (this) {
            case NewDay _ -> Field.Of.DAY;
            case NewWheels _ -> Field.Of.WHEELS;
            case Cancel _ -> Field.Of.CANCELLED;
        });
    }
}
