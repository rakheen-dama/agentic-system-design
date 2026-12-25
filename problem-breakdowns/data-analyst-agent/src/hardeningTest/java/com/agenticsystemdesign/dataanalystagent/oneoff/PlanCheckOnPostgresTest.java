package com.agenticsystemdesign.dataanalystagent.oneoff;

import static java.util.stream.Collectors.toSet;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.dataanalystagent.compile.OneOffQuery;
import com.agenticsystemdesign.dataanalystagent.gate.Gate;
import com.agenticsystemdesign.dataanalystagent.support.WithDatabase;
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

    /** Every WITH query reads the one before it twice, so the joins double 40 times. The check gives up, not the app. */
    @Test
    void aQueryThatDoublesItsJoinsIsRefusedInsteadOfFillingTheMemory() {
        StringBuilder sql = new StringBuilder("WITH w0 AS (SELECT 1 AS x)");
        for (int i = 1; i <= 40; i++) {
            sql.append(", w%d AS (SELECT a.x FROM w%d a, w%d b)".formatted(i, i - 1, i - 1));
        }
        assertThat(check.problem(gate.plan(new OneOffQuery(sql + " SELECT sum(x) FROM w40"))))
                .hasValue("The query joins too many subqueries to be checked.");
    }
}
