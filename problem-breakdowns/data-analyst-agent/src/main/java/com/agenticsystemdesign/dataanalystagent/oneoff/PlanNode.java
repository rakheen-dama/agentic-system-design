package com.agenticsystemdesign.dataanalystagent.oneoff;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import tools.jackson.databind.JsonNode;

/** One step of a plan, as {@code EXPLAIN (VERBOSE, COSTS OFF, FORMAT JSON)} describes it. */
record PlanNode(JsonNode json) {

    private static final Pattern CALL = Pattern.compile("\\b([a-z_]\\w*)\\((DISTINCT )?");
    private static final Pattern COLUMN = Pattern.compile("(\"[^\"]+\"|\\b[a-z_]\\w*)\\.(?:\"[^\"]+\"|\\w+|\\*)");
    private static final String WITHIN_GROUP = " WITHIN GROUP (";

    /** @param reads the aliases of the tables whose columns are in the call's argument */
    record Call(String function, boolean distinct, Set<String> reads) { }

    /** Empty if the step reads no table. */
    String table() {
        return text("Relation Name");
    }

    String alias() {
        return text("Alias");
    }

    boolean aggregates() {
        return Set.of("Aggregate", "WindowAgg").contains(type());
    }

    /** From here on there is one row for each group, however many went in. */
    boolean groups() {
        return Set.of("Aggregate", "Group", "Unique", "SetOp").contains(type());
    }

    boolean isUnionAll() {
        return Set.of("Append", "Merge Append").contains(type());
    }

    /** The name of the {@code WITH} query whose rows this step reads, or empty. */
    String readsWith() {
        return text("CTE Name");
    }

    /** The name of the {@code WITH} query that this step works out, or empty. */
    String isWith() {
        String name = text("Subplan Name");
        return name.startsWith("CTE ") ? name.substring(4) : "";
    }

    /** The steps whose rows this one passes on: no sub-plans, and not the side that a semi- or anti-join only tests. */
    List<PlanNode> inputs() {
        List<PlanNode> inputs = children()
                .filter(child -> !Set.of("SubPlan", "InitPlan").contains(child.text("Parent Relationship"))).toList();
        return switch (text("Join Type")) {
            case "Semi", "Anti" -> inputs.subList(0, 1);
            case "Right Semi", "Right Anti" -> inputs.subList(1, 2);
            default -> inputs;
        };
    }

    List<PlanNode> withAllBelow(Work work) {
        List<PlanNode> steps = new ArrayList<>(List.of(this));
        for (int i = 0; i < steps.size(); i++) { // it grows on the way
            work.spend(1);
            steps.addAll(i + 1, steps.get(i).children().toList());
        }
        return steps;
    }

    /** Every function call in the step's output and in its {@code HAVING}, those inside other calls too. */
    List<Call> calls() {
        String text = Stream.concat(json.path("Output").valueStream(), Stream.of(json.path("Filter")))
                .map(part -> part.asString("")).collect(Collectors.joining(" ")).replaceAll("'[^']*'", "''"); // 'it''s' is two of them
        List<Call> calls = new ArrayList<>();
        Matcher call = CALL.matcher(text);
        while (call.find()) {
            int end = closing(text, call.end());
            String argument = text.substring(call.end(), end);
            if (text.startsWith(WITHIN_GROUP, end + 1)) { // a median's argument stands behind it
                int start = end + 1 + WITHIN_GROUP.length();
                argument += " " + text.substring(start, closing(text, start));
            }
            Set<String> reads = new LinkedHashSet<>();
            COLUMN.matcher(argument).results().forEach(column -> reads.add(column.group(1).replace("\"", "")));
            calls.add(new Call(call.group(1), call.group(2) != null, reads));
        }
        return calls;
    }

    /** Where the bracket that was opened just before {@code start} closes. */
    private static int closing(String text, int start) {
        int open = 1;
        int i = start;
        while (i < text.length() && (open += switch (text.charAt(i)) {
            case '(' -> 1;
            case ')' -> -1;
            default -> 0;
        }) > 0) {
            i++;
        }
        return i;
    }

    private Stream<PlanNode> children() {
        return json.path("Plans").valueStream().map(PlanNode::new);
    }

    String type() {
        return text("Node Type");
    }

    private String text(String field) {
        return json.path(field).asString("");
    }
}
