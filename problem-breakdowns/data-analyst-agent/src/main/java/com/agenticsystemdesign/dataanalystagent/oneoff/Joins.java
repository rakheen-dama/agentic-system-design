package com.agenticsystemdesign.dataanalystagent.oneoff;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/** Which clean tables are joined below a step of a plan: one list for each branch of a {@code UNION ALL}. */
class Joins {

    /** Two branches joined to two make four lists, and a WITH query that joins the one before it twice doubles them. */
    private static final int MOST_COMBINATIONS = 10_000;

    static class TooMany extends RuntimeException { }

    private final Schema schema;
    private final Map<String, PlanNode> withQueries = new HashMap<>();
    private long combinations;

    Joins(PlanNode plan, Schema schema) {
        this.schema = schema;
        for (PlanNode step : plan.withAllBelow()) {
            withQueries.put(step.isWith(), step);
        }
        withQueries.remove(""); // the steps that are none
    }

    /** @throws TooMany before it takes too much time or memory */
    List<List<PlanNode>> below(PlanNode step) {
        List<List<PlanNode>> joined = List.of(List.of());
        for (PlanNode input : step.inputs()) {
            joined = combine(joined, from(input));
        }
        return joined;
    }

    private List<List<PlanNode>> from(PlanNode step) {
        if (step.groups()) {
            return List.of(List.of()); // one row for each group: nothing below is multiplied any more
        }
        if (schema.hasTable(step.table())) {
            return List.of(List.of(step));
        }
        if (step.isUnionAll()) {
            return step.inputs().stream().flatMap(branch -> from(branch).stream()).toList();
        }
        PlanNode withQuery = withQueries.get(step.readsWith());
        return withQuery == null ? below(step) : from(withQuery);
    }

    private List<List<PlanNode>> combine(List<List<PlanNode>> left, List<List<PlanNode>> right) {
        combinations += (long) left.size() * right.size();
        if (combinations > MOST_COMBINATIONS) {
            throw new TooMany();
        }
        List<List<PlanNode>> both = new ArrayList<>();
        for (List<PlanNode> a : left) {
            for (List<PlanNode> b : right) {
                both.add(Stream.concat(a.stream(), b.stream()).toList());
            }
        }
        return both;
    }
}
