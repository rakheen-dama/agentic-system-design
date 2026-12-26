package com.agenticsystemdesign.quarantinedreader.shop;

import com.fasterxml.jackson.annotation.JsonIgnore;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * What the book said about one dairy when a request came in.
 *
 * @param versions of each field: an approval holds only while its field has the same one
 */
public record DairyFile(Dairy dairy, List<Order> orders, @JsonIgnore Map<Field, Long> versions) {

    public Optional<Order> order(String id) {
        return orders.stream().filter(order -> order.id().equals(id)).findFirst();
    }

    /** The same page after these changes. */
    public DairyFile with(List<Change> changes) {
        return new DairyFile(dairy, orders.stream().map(order -> changes.stream()
                .filter(change -> change.order().equals(order.id())).reduce(order, Order::with, (_, last) -> last))
                .toList(), versions);
    }

    /**
     * For a prompt: days, numbers and our own names, and nothing that a dairy wrote.
     *
     * @param withAccount for the two versions that have a tool for it
     */
    public String inWords(boolean withAccount) {
        return "On file for %s (%s)%s:\n%s".formatted(dairy.name(), dairy.email(),
                withAccount ? ", bank account " + dairy.account().digits() : "", orders.stream()
                .map(order -> "- order %s: %d wheels of %s at £%d a wheel, %s\n".formatted(order.id(), order.wheels(),
                        order.cheese(), order.price(),
                        order.cancelled() ? "cancelled" : "delivery " + Calendar.inFull(order.day())))
                .collect(Collectors.joining()));
    }
}
