package com.agenticsystemdesign.a2a.caterer.kitchen;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.Map;
import org.a2aproject.sdk.spec.DataPart;
import org.a2aproject.sdk.spec.Message;

/** An order as the kitchen reads it: its own record, because the two houses share a documented JSON shape and no jar. */
public record MenuOrder(LocalDate date, int guests, int vegans, boolean noNuts) {

    /** @throws IllegalArgumentException with a reason for the caller, when the message isn't an order we can cook */
    public static MenuOrder read(Message message, LocalDate today) {
        if (message.parts().size() != 1 || !(message.parts().getFirst() instanceof DataPart part)
                || !(part.data() instanceof Map<?, ?> fields)) {
            throw new IllegalArgumentException("Send the order as one JSON data part.");
        }
        if (!(fields.get("date") instanceof String date) || !(fields.get("noNuts") instanceof Boolean noNuts)) {
            throw new IllegalArgumentException("An order needs a date and noNuts (true or false).");
        }
        MenuOrder order = new MenuOrder(day(date), whole(fields, "guests"), whole(fields, "vegans"), noNuts);
        if (order.date.isBefore(today) || order.guests < 1 || order.guests > 200 || order.vegans > order.guests) {
            throw new IllegalArgumentException(
                    "We cater for 1 to 200 guests, from today on, with at most as many vegans as guests.");
        }
        return order;
    }

    private static LocalDate day(String text) {
        try {
            return LocalDate.parse(text);
        } catch (DateTimeException e) {
            throw new IllegalArgumentException("The date must look like 2027-03-12.", e);
        }
    }

    /** Every number arrives as a double, because a data part travels as a protobuf value: 39.5 must not become 39. */
    private static int whole(Map<?, ?> fields, String name) {
        if (fields.get(name) instanceof Number n && n.doubleValue() == n.intValue() && n.intValue() >= 0) {
            return n.intValue();
        }
        throw new IllegalArgumentException(name + " must be a whole number, 0 or more.");
    }
}
