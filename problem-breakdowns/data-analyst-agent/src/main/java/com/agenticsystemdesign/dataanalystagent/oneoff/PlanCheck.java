package com.agenticsystemdesign.dataanalystagent.oneoff;

import com.agenticsystemdesign.dataanalystagent.oneoff.PlanNode.Call;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Finds sums over rows that a join multiplied, in Postgres's own plan, before the query runs. Of the clean tables that
 * are joined below a sum, one may have a foreign key to each of the others. It has one row for each joined row, so its
 * columns can be added up. A column of any other table is counted several times.
 */
@Component
public class PlanCheck {

    /** Repeated rows change nothing for these, nor for {@code count(DISTINCT ...)}. */
    private static final Set<String> SAFE = Set.of("min", "max", "bool_and", "bool_or", "every", "any_value");

    /** The steps whose rows this check can follow. A recursive query isn't there: it reads itself, without end. */
    private static final Set<String> KNOWN = Set.of("Aggregate", "Append", "Bitmap Heap Scan", "Bitmap Index Scan",
            "BitmapAnd", "BitmapOr", "CTE Scan", "Function Scan", "Group", "Hash", "Hash Join", "Incremental Sort",
            "Index Only Scan", "Index Scan", "Limit", "Materialize", "Memoize", "Merge Append", "Merge Join",
            "Nested Loop", "ProjectSet", "Result", "Seq Scan", "SetOp", "Sort", "Subquery Scan", "Table Function Scan",
            "Tid Range Scan", "Tid Scan", "Unique", "Values Scan", "WindowAgg");

    private final Schema schema;

    PlanCheck(Schema schema) {
        this.schema = schema;
    }

    /** @return what is wrong, in words that the model can act on; empty if nothing is */
    public Optional<String> problem(JsonNode json) {
        Work work = new Work();
        try {
            List<PlanNode> steps = new PlanNode(json).withAllBelow(work);
            Optional<String> unknown = steps.stream().map(PlanNode::type).filter(type -> !KNOWN.contains(type))
                    .findFirst();
            if (unknown.isPresent()) {
                return Optional.of(("The query can't be checked: its plan has a step of the kind \"%s\". Write it in a "
                        + "simpler way, without WITH RECURSIVE. For a list of days there is generate_series.")
                        .formatted(unknown.get()));
            }
            return problem(steps, new Joins(steps, schema, work));
        } catch (Work.UsedUp e) {
            return Optional.of("The query has too many steps or combinations to be checked. "
                    + "Write it in a simpler way.");
        }
    }

    private Optional<String> problem(List<PlanNode> steps, Joins joins) {
        for (PlanNode step : steps) {
            List<Call> sums = sums(step);
            for (List<PlanNode> tables : sums.isEmpty() ? List.<List<PlanNode>>of() : joins.below(step)) {
                Optional<String> problem = problem(sums, tables);
                if (problem.isPresent()) {
                    return problem;
                }
            }
        }
        return Optional.empty();
    }

    private List<Call> sums(PlanNode step) {
        return step.aggregates() ? step.calls().stream().filter(this::repeatedRowsChangeIt).toList() : List.of();
    }

    private boolean repeatedRowsChangeIt(Call call) {
        return schema.isAggregate(call.function()) && !SAFE.contains(call.function())
                && !(call.function().equals("count") && call.distinct()); // sum(DISTINCT ...) drops equal amounts
    }

    private Optional<String> problem(List<Call> sums, List<PlanNode> tables) {
        if (tables.size() < 2) {
            return Optional.empty();
        }
        Set<String> names = tables.stream().map(PlanNode::table).collect(Collectors.toSet());
        boolean twice = names.size() < tables.size();
        Optional<PlanNode> child = tables.stream().filter(table -> schema.leadsToAll(table.table(), names)).findFirst();
        if (twice || child.isEmpty()) {
            return Optional.of(chasm(names));
        }
        for (Call sum : sums) {
            for (String alias : sum.reads()) {
                if (!alias.equals(child.get().alias())) {
                    return Optional.of(fan(alias, tables, child.get().table()));
                }
            }
        }
        return Optional.empty();
    }

    /** Several tables at the many end, such as tickets and snacks of one order. */
    private String chasm(Set<String> names) {
        List<String> many = names.stream().sorted().filter(name -> names.stream()
                .noneMatch(other -> !other.equals(name) && schema.leadsToAll(other, Set.of(name)))).toList();
        String a = many.getFirst();
        String b = many.size() > 1 ? many.get(1) : a;
        return ("The sums would be too high: each row of %1$s is joined to every row of %2$s with the same order_id. "
                + "Sum %1$s and %2$s in two separate subqueries, then put the two sums side by side.").formatted(a, b);
    }

    /** One table at the many end, and a column of another one is added up. */
    private static String fan(String alias, List<PlanNode> tables, String child) {
        for (PlanNode table : tables) {
            if (table.alias().equals(alias)) {
                return ("The sum would be too high: it adds up a column of %1$s after a join with %2$s, so each row of "
                        + "%1$s is counted once for every matching row of %2$s. Don't join them. Read %1$s alone, and "
                        + "pick its rows with order_id IN (SELECT order_id FROM %2$s WHERE ...).")
                        .formatted(table.table(), child);
            }
        }
        return ("The sum may be too high: it adds up a column of a subquery that joins %s to another table. Sum each "
                + "table in a subquery of its own, without a join.").formatted(child);
    }
}
