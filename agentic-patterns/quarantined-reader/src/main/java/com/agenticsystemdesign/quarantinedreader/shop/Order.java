package com.agenticsystemdesign.quarantinedreader.shop;

import java.time.LocalDate;

/**
 * One order as the book has it. Cheese and dairy come from our own file; nothing that a model proposes is a text.
 *
 * @param price        in pounds, for one wheel
 * @param agreedWheels as in the original order, or the number that Orla clicked last; the same goes for the day
 */
public record Order(String id, String dairy, String cheese, int price, int wheels, LocalDate day, boolean cancelled,
                    int agreedWheels, LocalDate agreedDay) {

    /** "Blue" of "Harrowmere Blue": what Orla calls it. */
    public String kind() {
        return cheese.substring(cheese.lastIndexOf(' ') + 1);
    }

    public boolean has(Change change) {
        return with(change).equals(this);
    }

    public Order with(Change change) {
        return switch (change) {
            case Change.NewDay it -> with(wheels, it.day(), cancelled, agreedWheels, agreedDay);
            case Change.NewWheels it -> with(it.wheels(), day, cancelled, agreedWheels, agreedDay);
            case Change.Cancel _ -> with(wheels, day, true, agreedWheels, agreedDay);
        };
    }

    /** What the book has now is what Orla wants: the limits for the next letter are measured from here. */
    public Order agreed(Field.Of field) {
        return with(wheels, day, cancelled, field == Field.Of.WHEELS ? wheels : agreedWheels,
                field == Field.Of.DAY ? day : agreedDay);
    }

    private Order with(int wheels, LocalDate day, boolean cancelled, int agreedWheels, LocalDate agreedDay) {
        return new Order(id, dairy, cheese, price, wheels, day, cancelled, agreedWheels, agreedDay);
    }
}
