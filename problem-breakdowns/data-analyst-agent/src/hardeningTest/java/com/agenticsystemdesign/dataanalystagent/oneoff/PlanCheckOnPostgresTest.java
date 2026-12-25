package com.agenticsystemdesign.dataanalystagent.oneoff;

import static java.util.stream.Collectors.toSet;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.dataanalystagent.compile.OneOffQuery;
import com.agenticsystemdesign.dataanalystagent.gate.Gate;
import com.agenticsystemdesign.dataanalystagent.support.WithDatabase;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The plan check against the database: a new version of Postgres may plan, or print, in another way. */
class PlanCheckOnPostgresTest extends WithDatabase {

    @Autowired private PlanCheck check;
    @Autowired private Gate gate;

    @Test
    void thisPostgresPlansTheQueriesAsTheFileSays() {
        Set<String> refusedNow = refused(true);
        assertThat(refusedNow).isEqualTo(refused(false)).hasSize(21);
    }

    private Set<String> refused(boolean planNow) {
        return PlanCheckTest.cases().valueStream()
                .filter(query -> check.problem(planNow ? gate.plan(new OneOffQuery(query.path("sql").asString()))
                        : query.path("plan")).isPresent())
                .map(query -> query.path("name").asString()).collect(toSet());
    }

    /** "Takings per day", as a model may well write it. */
    @Test
    void aRecursiveQueryIsRefusedAndNotACrash() {
        assertThat(check.problem(gate.plan(new OneOffQuery("""
                WITH RECURSIVE d(day) AS (SELECT date '2026-04-06' UNION ALL SELECT day + 1 FROM d WHERE day < '2026-04-12')
                SELECT day, sum(takings) FROM d JOIN order_facts ON business_day = day GROUP BY day"""))))
                .hasValueSatisfying(problem -> assertThat(problem).contains("without WITH RECURSIVE"));
    }

    /** Every WITH query reads the one before it twice. The check gives up in words, and not the app for want of memory. */
    @Test
    void aQueryThatDoublesItselfIsRefusedInsteadOfFillingTheMemory() {
        for (String twice : List.of("SELECT a.x FROM w%1$d a, w%1$d b", "TABLE w%1$d UNION ALL TABLE w%1$d")) {
            StringBuilder sql = new StringBuilder("WITH w0 AS (SELECT takings AS x FROM order_facts)");
            for (int i = 1; i <= 28; i++) {
                sql.append(", w%d AS (%s)".formatted(i, twice.formatted(i - 1)));
            }
            assertThat(check.problem(gate.plan(new OneOffQuery(sql + " SELECT sum(x) FROM w28")))).as(twice)
                    .hasValueSatisfying(problem -> assertThat(problem).contains("too many steps or combinations"));
        }
    }
}
