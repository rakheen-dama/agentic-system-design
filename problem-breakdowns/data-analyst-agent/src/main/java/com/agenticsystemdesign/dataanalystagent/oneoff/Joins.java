package com.agenticsystemdesign.dataanalystagent.oneoff;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/** Which clean tables are joined below a step of a plan: one list for each branch of a {@code UNION ALL}. */
class Joins {

    private final Schema schema;
    private final Work work;
    private final Map<String, PlanNode> withQueries = new HashMap<>();

    Joins(List<PlanNode> steps, Schema schema, Work work) {
        this.schema = schema;
        this.work = work;
        for (PlanNode step : steps) {
            withQueries.put(step.isWith(), step);
        }
        withQueries.remove(""); // the steps that are none
    }

    List<List<PlanNode>> below(PlanNode step) {
        List<List<PlanNode>> joined = List.of(List.of());
        for (PlanNode input : step.inputs()) {
            joined = combine(joined, from(input));
        }
        return joined;
    }

    private List<List<PlanNode>> from(PlanNode step) {
        work.spend(1);
        if (step.groups()) {
            return List.of(List.of()); // one row for each group: nothing below is multiplied any more
        }
        if (schema.hasTable(step.table())) {
            return List.of(List.of(step));
        }
        if (step.isUnionAll()) {
            List<List<PlanNode>> branches = new ArrayList<>();
            for (PlanNode branch : step.inputs()) {
                List<List<PlanNode>> lists = from(branch);
                work.spend(lists.size());
                branches.addAll(lists);
            }
            return branches;
        }
        PlanNode withQuery = withQueries.get(step.readsWith());
        return withQuery == null ? below(step) : from(withQuery);
    }

    private List<List<PlanNode>> combine(List<List<PlanNode>> left, List<List<PlanNode>> right) {
        List<List<PlanNode>> both = new ArrayList<>();
        for (List<PlanNode> a : left) {
            for (List<PlanNode> b : right) {
                work.spend(1 + a.size() + b.size());
                both.add(Stream.concat(a.stream(), b.stream()).toList());
            }
        }
        return both;
    }
}
