package com.agenticsystemdesign.incidentinvestigationagent.catalog;

import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;

/** An edge in the service graph: {@code source} depends on {@code target}. */
public record Relationship(String source, String target, Kind kind) {

    public enum Kind { CALLS, USES_DB, READS_CACHE }

    /** {@code payments (CALLS), orders-db (USES_DB)}, naming each edge's other end; {@code none} when empty. */
    public static String describe(List<Relationship> edges, Function<Relationship, String> otherEnd) {
        return edges.isEmpty() ? "none" : edges.stream().map(r -> otherEnd.apply(r) + " (" + r.kind() + ")")
                .collect(Collectors.joining(", "));
    }
}
