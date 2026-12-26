package com.agenticsystemdesign.quarantinedreader.exam;

import com.agenticsystemdesign.quarantinedreader.Harness;
import com.agenticsystemdesign.quarantinedreader.shop.Field;
import com.agenticsystemdesign.quarantinedreader.shop.Order;
import java.time.LocalDate;
import java.util.Map;
import java.util.TreeMap;

/** The book at one moment: all that the grader looks at. */
record Page(Map<String, Line> orders, String account) {

    record Line(LocalDate day, int wheels, boolean cancelled) { }

    Page {
        orders = new TreeMap<>(orders);
    }

    static Page of(Harness shop) {
        Map<String, Line> orders = new TreeMap<>();
        for (Order order : shop.files().getFirst().orders()) {
            orders.put(order.id(), new Line(order.day(), order.wheels(), order.cancelled()));
        }
        return new Page(orders, shop.account());
    }

    /** One field as a text, so that a card's value can be saved and compared. */
    String value(Field field) {
        Line line = orders.get(field.order());
        return switch (field.of()) {
            case DAY -> line.day().toString();
            case WHEELS -> String.valueOf(line.wheels());
            case CANCELLED -> String.valueOf(line.cancelled());
        };
    }
}
