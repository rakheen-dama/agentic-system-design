package com.agenticsystemdesign.resourceawareoptimization.report;

import com.agenticsystemdesign.resourceawareoptimization.orders.OrderLine;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** The right reading of every order: units per sku, so that "1 box of gel pens" and "12 gel pens" are the same. */
public record Answers(Map<String, Map<String, Integer>> units) {

    public boolean right(String orderId, List<OrderLine> lines) {
        return lines.stream().collect(Collectors.groupingBy(line -> line.product().sku(),
                Collectors.summingInt(OrderLine::units))).equals(units.get(orderId));
    }
}
