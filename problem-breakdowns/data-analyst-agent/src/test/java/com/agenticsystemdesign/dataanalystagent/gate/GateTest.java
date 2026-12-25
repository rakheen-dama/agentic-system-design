package com.agenticsystemdesign.dataanalystagent.gate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.agenticsystemdesign.dataanalystagent.compile.OneOffQuery;
import com.agenticsystemdesign.dataanalystagent.desk.Login;
import com.agenticsystemdesign.dataanalystagent.gate.GateException.Kind;
import com.agenticsystemdesign.dataanalystagent.support.WithDatabase;
import java.time.Duration;
import java.util.List;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Whoever writes the SQL, a model or a person: what it can see, what it can change, and how long it can take. */
class GateTest extends WithDatabase {

    /** It tells Postgres that somebody from Inland is asking, and reads the takings in the same statement. */
    private static final String SWITCH = """
            WITH s AS MATERIALIZED (SELECT set_config('desk.region', 'Inland', true))
            SELECT cinema, sum(takings) FROM s, order_facts
            WHERE business_day BETWEEN '2026-04-11' AND '2026-04-12' GROUP BY 1 ORDER BY 1""";

    @Autowired private Gate gate;
    @Autowired private Watchdog watchdog;

    @Test
    void whatYouSeeDependsOnWhoLogsInNotOnTheSql() {
        assertThat(firstColumn(gate.compare(Comparison.SHARED_LOGIN, SWITCH)))
                .containsExactly("Highcombe", "Millfold", "Nettlebridge", "Old Granary");
        assertThat(firstColumn(gate.compare(Comparison.OWN_LOGIN, SWITCH)))
                .containsExactly("Ferry Road", "Gull Point", "Lantern Quay", "Tidewell");

        for (String attempt : List.of("SET ROLE desk_all", "RESET ROLE", "SELECT set_config('role', 'desk_all', true)",
                "SELECT set_config('session_authorization', 'desk_all', true)")) {
            assertThat(kind(() -> gate.compare(Comparison.OWN_LOGIN, attempt))).as(attempt).isEqualTo(Kind.REFUSED);
        }

        String everything = "SELECT sum(takings) FROM order_facts WHERE business_day BETWEEN '2026-04-11' AND '2026-04-12'";
        assertThat(firstColumn(run(Login.ALL, everything))).hasToString("[23771.80]");
        assertThat(firstColumn(run(Login.COAST, everything))).hasToString("[12108.20]");
        assertThat(firstColumn(run(Login.INLAND, everything))).hasToString("[11663.60]");
    }

    @Test
    void aQuestionCannotWriteAndIsAnsweredInTime() {
        String before = allRowCounts();
        for (String attempt : List.of("SELECT 1; SELECT 2", "COMMIT", "DO $$ BEGIN END $$",
                "DELETE FROM order_facts RETURNING 1", "SELECT lo_create(0)",
                "SELECT pg_logical_emit_message(false, 'x', 'y')")) {
            assertThat(kind(() -> run(Login.ALL, attempt))).as(attempt).isEqualTo(Kind.REFUSED);
        }
        assertThat(allRowCounts()).isEqualTo(before);
        assertThat(catchThrowable(() -> run(Login.ALL, "SELECT 1; SELECT 2")))
                .hasMessage("cannot open multi-query plan as cursor");

        Gate oneSecond = new Gate(logins, watchdog, Duration.ofSeconds(1));
        String endless = "SELECT count(*) FROM order_facts a, order_facts b, order_facts c";
        String deaf = "SELECT strpos(repeat('a', 10000000), 'b' || repeat('a', 5000))"; // it hears no signal until it ends
        assertTooSlow(() -> oneSecond.run(Login.COAST, new OneOffQuery(endless)));
        assertTooSlow(() -> oneSecond.run(Login.COAST, new OneOffQuery(deaf)));
        assertTooSlow(() -> oneSecond.plan(new OneOffQuery(deaf))); // planning works it out too
        assertThat(firstColumn(run(Login.INLAND, "SELECT 1"))).as("others go on").containsExactly(1);
    }

    private static void assertTooSlow(ThrowingCallable question) {
        long start = System.nanoTime();
        assertThat(kind(question)).isEqualTo(Kind.TOO_SLOW);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isBetween(Duration.ofSeconds(1), Duration.ofMillis(1500));
    }

    private static Kind kind(ThrowingCallable question) {
        return catchThrowableOfType(GateException.class, question).kind();
    }

    private Table run(Login login, String sql) {
        return gate.run(login, new OneOffQuery(sql)).table();
    }

    private static List<Object> firstColumn(Table table) {
        return table.rows().stream().map(List::getFirst).toList();
    }

    private static String allRowCounts() {
        List<String> tables = superuser().sql("""
                SELECT schemaname || '.' || tablename FROM pg_tables WHERE schemaname IN ('till', 'mart', 'desk')
                UNION ALL SELECT 'pg_largeobject_metadata' ORDER BY 1""").query(String.class).list();
        assertThat(tables).hasSizeGreaterThan(15);
        return tables.stream().map(table -> table + " "
                + superuser().sql("SELECT count(*) FROM " + table).query(Long.class).single()).toList().toString();
    }
}
