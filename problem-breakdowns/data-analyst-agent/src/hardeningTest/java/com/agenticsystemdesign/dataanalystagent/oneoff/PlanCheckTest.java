package com.agenticsystemdesign.dataanalystagent.oneoff;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** The queries of plans.json were written to test the check: each with its plan, and whether its result is right. */
class PlanCheckTest {

    private static final Map<String, Set<String>> KEYS = Map.of("cinemas", Set.of("cinemas"),
            "closures", Set.of("closures", "cinemas"), "access", Set.of("access", "cinemas"),
            "order_facts", Set.of("order_facts", "cinemas"),
            "ticket_facts", Set.of("ticket_facts", "order_facts", "cinemas"),
            "snack_facts", Set.of("snack_facts", "order_facts", "cinemas"));
    private static final Set<String> AGGREGATES =
            Set.of("sum", "avg", "count", "min", "max", "regr_sxx", "percentile_cont");
    private static final PlanCheck CHECK = new PlanCheck(new Schema(KEYS, AGGREGATES));

    static JsonNode cases() {
        try (InputStream file = PlanCheckTest.class.getResourceAsStream("/plans.json")) {
            return JsonMapper.builder().build().readTree(file);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Known, and in the README: the check sees multiplied rows, not every way to be wrong. */
    @Test
    void whatItMissesAndWhatItRefusesWronglyIsKnown() {
        List<String> misses = new ArrayList<>();
        List<String> falseAlarms = new ArrayList<>();
        int caught = 0;
        for (JsonNode query : cases()) {
            boolean refused = CHECK.problem(query.path("plan")).isPresent();
            boolean right = query.path("right").asBoolean();
            if (right && refused) {
                falseAlarms.add(query.path("name").asString());
            } else if (!right && !refused) {
                misses.add(query.path("name").asString());
            } else if (refused) {
                caught++;
            }
        }
        assertThat(misses).containsExactlyInAnyOrder("count(*) of orders over tickets", "subquery grouped wrongly",
                "join to VALUES with a repeat", "cross join generate_series", "UNION ALL of the same rows",
                "max per order then sum over tickets", "rows without an aggregate");
        assertThat(falseAlarms).containsExactlyInAnyOrder("parent in CASE", "LQ closed-day test by join",
                "child column in a CTE that joins");
        assertThat(caught).isEqualTo(18);
    }

    @Test
    void theModelIsToldWhichTableToReadAlone() {
        assertThat(problem("round(sum) nested + left join")).hasValue("The sum would be too high: it adds up a column of "
                + "order_facts after a join with snack_facts, so each row of order_facts is counted once for every matching "
                + "row of snack_facts. Don't join them. Read order_facts alone, and pick its rows with order_id IN "
                + "(SELECT order_id FROM snack_facts WHERE ...).");
        assertThat(problem("materialized CTE")).hasValue("The sum may be too high: it adds up a column of a subquery that "
                + "joins ticket_facts to another table. Sum each table in a subquery of its own, without a join.");
        assertThat(problem("tickets beside snacks")).hasValue("The sums would be too high: each row of snack_facts is "
                + "joined to every row of ticket_facts with the same order_id. Sum snack_facts and ticket_facts in two "
                + "separate subqueries, then put the two sums side by side.");
    }

    private static Optional<String> problem(String name) {
        for (JsonNode query : cases()) {
            if (query.path("name").asString().equals(name)) {
                return CHECK.problem(query.path("plan"));
            }
        }
        throw new IllegalArgumentException(name);
    }

    /** The side that a semi-join only tests multiplies nothing. Postgres 18 puts it first or second. */
    @Test
    void theTestedSideOfASemiJoinIsNotJoined() {
        String join = """
                {"Node Type": "Aggregate", "Output": ["sum(o.takings)"], "Plans": [
                  {"Node Type": "Hash Join", "Join Type": "%s", "Plans": [%s, %s]}]}""";
        String orders = "{\"Node Type\": \"Seq Scan\", \"Relation Name\": \"order_facts\", \"Alias\": \"o\"}";
        String tickets = "{\"Node Type\": \"Seq Scan\", \"Relation Name\": \"ticket_facts\", \"Alias\": \"t\"}";
        for (String kind : List.of("Semi", "Anti")) {
            assertThat(check(join.formatted(kind, orders, tickets))).as(kind).isEmpty();
            assertThat(check(join.formatted("Right " + kind, tickets, orders))).as("Right " + kind).isEmpty();
        }
        assertThat(check(join.formatted("Inner", orders, tickets))).isPresent();
    }

    /** A recursive query reads itself: following it back never ended, and took the question down with it. */
    @Test
    void aStepThatTheCheckCannotFollowIsRefusedInWords() {
        String recursive = """
                {"Node Type": "Aggregate", "Output": ["sum(o.takings)"], "Plans": [
                  {"Node Type": "Recursive Union", "Subplan Name": "CTE d", "Parent Relationship": "InitPlan", "Plans": [
                    {"Node Type": "Result"}, {"Node Type": "WorkTable Scan", "CTE Name": "d", "Alias": "d_1"}]},
                  {"Node Type": "CTE Scan", "CTE Name": "d", "Alias": "d"}]}""";
        assertThat(check(recursive)).hasValue("The query can't be checked: its plan has a step of the kind \"Recursive "
                + "Union\". Write it in a simpler way, without WITH RECURSIVE. For a list of days there is generate_series.");
        assertThat(check("{\"Node Type\": \"Gather\", \"Plans\": [{\"Node Type\": \"Seq Scan\"}]}")).isPresent();
        assertThat(check("{}")).as("no plan at all").isPresent();
    }

    /** Each is small on paper, and doubles or never ends for whoever follows it. One budget covers them all. */
    @Test
    void aPlanThatIsTooMuchWorkIsRefusedInWordsAndQuickly() {
        String orders = "{\"Node Type\": \"Seq Scan\", \"Relation Name\": \"order_facts\", \"Alias\": \"o\"}";
        String unions = doubled("\"Node Type\": \"Append\"", orders, 60);
        String joins = doubled("\"Node Type\": \"Nested Loop\", \"Join Type\": \"Inner\"", orders, 60);
        String circle = """
                {"Node Type": "Aggregate", "Output": ["sum(a.x)"], "Plans": [
                  {"Node Type": "Append", "Subplan Name": "CTE a", "Parent Relationship": "InitPlan", "Plans": [
                    {"Node Type": "CTE Scan", "CTE Name": "a", "Alias": "b"}]},
                  {"Node Type": "CTE Scan", "CTE Name": "a", "Alias": "a"}]}""";
        // Ten branches, joined to themselves eight times: 90 steps, and a hundred million combinations.
        String union = "{\"Node Type\": \"Append\", \"Plans\": [%s]}".formatted(String.join(", ", Collections.nCopies(10, orders)));
        String product = "{\"Node Type\": \"Aggregate\", \"Output\": [\"sum(o.takings)\"], \"Plans\": [%s]}".formatted(
                String.join(", ", Collections.nCopies(8, union)));
        for (String plan : List.of(unions, joins, circle, product)) {
            assertTimeoutPreemptively(Duration.ofSeconds(2), () -> assertThat(check(plan))
                    .hasValue("The query has too many steps or combinations to be checked. Write it in a simpler way."));
        }

        JsonMapper json = JsonMapper.builder().build();
        ObjectNode deep = json.createObjectNode().put("Node Type", "Limit");
        for (int i = 0; i < 100_000; i++) {
            ObjectNode outer = json.createObjectNode().put("Node Type", "Limit");
            outer.putArray("Plans").add(deep);
            deep = outer;
        }
        assertThat(CHECK.problem(deep)).hasValueSatisfying(problem -> assertThat(problem).contains("too many steps"));
    }

    /** {@code WITH w0 AS (...), w1 AS (w0 twice), w2 AS (w1 twice) ... SELECT sum(x)} from the last one. */
    private static String doubled(String step, String first, int times) {
        StringBuilder plans = new StringBuilder(first.replaceFirst("}$",
                ", \"Subplan Name\": \"CTE w0\", \"Parent Relationship\": \"InitPlan\"}"));
        String scan = "{\"Node Type\": \"CTE Scan\", \"CTE Name\": \"w%d\", \"Alias\": \"x\"}";
        for (int i = 1; i <= times; i++) {
            plans.append(", {%s, \"Subplan Name\": \"CTE w%d\", \"Parent Relationship\": \"InitPlan\", \"Plans\": [%s, %s]}"
                    .formatted(step, i, scan.formatted(i - 1), scan.formatted(i - 1)));
        }
        return "{\"Node Type\": \"Aggregate\", \"Output\": [\"sum(x.takings)\"], \"Plans\": [%s, %s]}"
                .formatted(plans, scan.formatted(times));
    }

    /** Postgres puts a finished text into the plan: {@code repeat('x', 200000)} is short, and what it gives isn't. */
    @Test
    void aLongTextInAQueryIsNoTroubleAndNoColumn() {
        String plan = """
                {"Node Type": "Aggregate", "Output": ["sum(o.takings) FILTER (WHERE (o.channel <> '%s'::text))"], "Plans": [
                  {"Node Type": "Seq Scan", "Relation Name": "order_facts", "Alias": "o"}]}""";
        assertThat(check(plan.formatted("x".repeat(200_000)))).isEmpty();
        assertThat(check(plan.formatted("it''s t.price, sum(t.price)".repeat(5_000)))).isEmpty();
    }

    private static Optional<String> check(String plan) {
        return CHECK.problem(JsonMapper.builder().build().readTree(plan));
    }
}
