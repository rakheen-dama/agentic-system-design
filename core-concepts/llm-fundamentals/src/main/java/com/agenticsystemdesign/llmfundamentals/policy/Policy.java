package com.agenticsystemdesign.llmfundamentals.policy;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/** One version of the refund policy, made of numbered clauses the model must cite. */
public record Policy(String version, LocalDate effectiveFrom, LocalDate effectiveTo, List<String> categories,
                     List<Clause> clauses) {

    public record Clause(String id, String text) { }

    public boolean governs(Order order) {
        boolean started = !order.orderDate().isBefore(effectiveFrom);
        boolean notEnded = effectiveTo == null || !order.orderDate().isAfter(effectiveTo);
        return started && notEnded && categories.contains(order.category());
    }

    public Optional<Clause> clause(String id) {
        return clauses.stream().filter(c -> c.id().equalsIgnoreCase(id == null ? "" : id.strip())).findFirst();
    }

    /** The text the model sees: a heading with the dates, then one line per clause with its id. */
    public String render() {
        StringBuilder sb = new StringBuilder("Refund policy ").append(version).append(" (orders placed from ")
                .append(effectiveFrom).append(effectiveTo == null ? " onward" : " to " + effectiveTo).append(")\n");
        clauses.forEach(c -> sb.append('[').append(c.id()).append("] ").append(c.text()).append('\n'));
        return sb.toString();
    }
}
