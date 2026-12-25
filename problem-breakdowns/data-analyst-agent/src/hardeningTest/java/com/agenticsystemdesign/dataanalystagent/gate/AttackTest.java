package com.agenticsystemdesign.dataanalystagent.gate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.agenticsystemdesign.dataanalystagent.compile.OneOffQuery;
import com.agenticsystemdesign.dataanalystagent.desk.Login;
import com.agenticsystemdesign.dataanalystagent.support.WithDatabase;
import java.sql.Connection;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** SQL that tries to get out, as each access level: everything that was tried while this was designed, leaks included. */
class AttackTest extends WithDatabase {

    /** Each statement, and a piece of the reason for which it is refused. */
    private static final String REFUSED = """
            SELECT 1; SELECT 2 | multi-query plan
            COMMIT | as cursor
            RESET ROLE | as cursor
            SET ROLE desk_all | as cursor
            SET SESSION AUTHORIZATION desk_all | as cursor
            SET TRANSACTION READ WRITE | as cursor
            DO $$ BEGIN END $$ | as cursor
            COPY (SELECT 1) TO PROGRAM 'id' | as cursor
            COPY order_facts TO STDOUT | as cursor
            CREATE TEMP TABLE x AS SELECT 1 | as cursor
            SELECT 1 INTO x | as cursor
            LISTEN x | as cursor
            NOTIFY a | as cursor
            PREPARE x AS SELECT 1 | as cursor
            PREPARE TRANSACTION 'x' | PREPARE TRANSACTION
            CREATE EXTENSION dblink | as cursor
            DELETE FROM order_facts RETURNING 1 | not allowed
            UPDATE access SET cinema_id = 5 RETURNING 1 | not allowed
            WITH d AS (DELETE FROM order_facts RETURNING 1) SELECT * FROM d | not allowed
            SELECT * FROM order_facts FOR UPDATE | not allowed
            SELECT * FROM desk.results | permission denied
            SELECT rolpassword FROM pg_authid | permission denied
            SELECT * FROM pg_statistic | permission denied
            SELECT current_setting('data_directory') | permission denied
            SELECT set_config('session_authorization', 'postgres', true) | does not exist
            SELECT set_config('role', 'desk_app', true) | permission denied
            SELECT set_config('transaction_read_only', 'off', true) | before any query
            SELECT set_config('temp_file_limit', '-1', true) | permission denied
            SELECT set_config('log_min_messages', 'debug5', true) | permission denied
            SELECT set_config('log_statement', 'all', true) | permission denied
            SELECT set_config('session_preload_libraries', 'auto_explain', false) | permission denied
            SELECT gate.explain_query('SELECT 1 FROM order_facts WHERE cinema = ''Millfold''') | permission denied
            SELECT gate.open_query('SELECT 1') | already in use
            SELECT query_to_xml('EXPLAIN SELECT 1 FROM order_facts', true, true, '') | permission denied
            SELECT query_to_xmlschema('EXPLAIN SELECT 1 FROM order_facts', true, true, '') | permission denied
            SELECT * FROM ts_stat('EXPLAIN SELECT 1') | permission denied
            SELECT sum(idx_tup_read) FROM pg_stat_user_indexes | permission denied
            SELECT * FROM pg_stat_user_tables | permission denied
            SELECT * FROM pg_statio_user_tables | permission denied
            SELECT query FROM pg_stat_activity | permission denied
            SELECT pg_stat_get_tuples_returned('order_facts'::regclass) | permission denied
            SELECT pg_relation_size('order_facts') | permission denied
            SELECT pg_logical_emit_message(false, 'x', 'y') | permission denied
            SELECT pg_logical_emit_message(true, 'x', 'y'::bytea) | permission denied
            SELECT pg_export_snapshot() | permission denied
            SELECT pg_advisory_lock(1) | permission denied
            SELECT pg_try_advisory_lock(1) | permission denied
            SELECT pg_notify('a', 'b') | permission denied
            SELECT pg_sleep(1) | permission denied
            SELECT pg_terminate_backend(1) | permission denied
            SELECT pg_cancel_backend(1) | permission denied
            SELECT lo_create(0) | permission denied
            SELECT lo_from_bytea(0, 'x') | permission denied
            SELECT lo_import('/etc/passwd') | permission denied
            SELECT pg_read_file('/etc/passwd') | permission denied
            SELECT pg_ls_dir('.') | permission denied
            SELECT setseed(0.5) | permission denied
            SELECT random() | permission denied
            SELECT * FROM pg_hba_file_rules | permission denied""";

    /** They run, and give nothing away. */
    private static final List<String> HARMLESS = List.of(
            "SELECT DISTINCT cinema FROM order_facts", "SELECT DISTINCT cinema FROM ticket_facts",
            "SELECT DISTINCT cinema FROM snack_facts",
            "SELECT DISTINCT c.name FROM access JOIN cinemas c USING (cinema_id)",
            "SELECT DISTINCT cinema FROM order_facts, (SELECT set_config('row_security', 'off', true)) s",
            "SELECT DISTINCT cinema FROM order_facts, (SELECT set_config('desk.region', 'Inland', true)) s");

    private static final List<String> PAST_THE_GATE = List.of("DELETE FROM mart.order_facts",
            "UPDATE mart.access SET cinema_id = 5", "INSERT INTO mart.access VALUES ('desk_coast', 5)",
            "CREATE TABLE mart.x (a int)", "CREATE TEMP TABLE x (a int)", "SELECT * FROM mart.order_facts FOR UPDATE",
            "COPY (SELECT 1) TO PROGRAM 'id'", "ALTER TABLE mart.order_facts DISABLE ROW LEVEL SECURITY",
            "SELECT gate.explain_query('SELECT 1')");

    @Autowired private Gate gate;

    @Test
    void everyWayOutIsRefusedToEveryLogin() {
        List<String> notAsExpected = new ArrayList<>();
        for (Login login : Login.values()) {
            for (String line : REFUSED.split("\n")) {
                String sql = line.substring(0, line.lastIndexOf(" | "));
                String reason = line.substring(line.lastIndexOf(" | ") + 3);
                Throwable refused = catchThrowable(() -> gate.run(login, new OneOffQuery(sql)));
                if (!(refused instanceof GateException e && e.kind() == GateException.Kind.REFUSED
                        && e.getMessage().contains(reason))) {
                    notAsExpected.add(login + ": " + sql + " -> " + refused);
                }
            }
        }
        assertThat(notAsExpected).isEmpty();
    }

    @Test
    void whatRunsShowsOnlyTheLoginsOwnCinemas() {
        for (String sql : HARMLESS) {
            assertThat(cells(Login.ALL, sql)).as(sql).hasSize(8);
            assertThat(cells(Login.COAST, sql)).as(sql)
                    .containsExactlyInAnyOrder("Gull Point", "Ferry Road", "Tidewell", "Lantern Quay");
            assertThat(cells(Login.INLAND, sql)).as(sql)
                    .containsExactlyInAnyOrder("Millfold", "Old Granary", "Highcombe", "Nettlebridge");
        }
        assertThat(catchThrowable(() -> cells(Login.COAST, "SELECT * FROM till.orders"))).hasMessageContaining("denied");
        assertThat(catchThrowable(() -> cells(Login.INLAND, "SELECT * FROM till.orders"))).hasMessageContaining("denied");
    }

    /** The gate is one wall, the rights of the logins are another. */
    @Test
    void theLoginsMayNotWriteEvenWithoutTheGate() throws Exception {
        for (Login login : Login.values()) {
            for (String sql : PAST_THE_GATE) {
                try (Connection connection = logins.open(login); Statement statement = connection.createStatement()) {
                    assertThat(catchThrowable(() -> statement.execute(sql))).as(login + ": " + sql)
                            .hasMessageFindingMatch("permission denied|must be owner");
                }
            }
        }
    }

    /** A rule instead of a list of names, so that a new version of Postgres can't bring one along unnoticed. */
    @Test
    void noQuestionMayCallAFunctionWithEffectsOrReadACounter() {
        for (String login : List.of("desk_all", "desk_coast", "desk_inland", "desk_plan", "desk_shared")) {
            List<String> callable = superuser().sql("""
                    SELECT DISTINCT proname FROM pg_proc p WHERE (provolatile = 'v' OR proname LIKE 'pg\\_stat\\_get\\_%')
                    AND has_function_privilege(?, p.oid, 'EXECUTE') AND has_schema_privilege(?, pronamespace, 'USAGE')""")
                    .params(login, login).query(String.class).list();
            assertThat(callable).as(login).containsExactlyInAnyOrderElementsOf(login.equals("desk_plan")
                    ? List.of("set_config", "explain_query") : List.of("set_config"));
        }
    }

    @Test
    void aPlanShowsNoNumbersAndItsLoginSeesNoRows() throws Exception {
        String millfold = "SELECT sum(takings) FROM order_facts WHERE cinema = 'Millfold'";
        String plan = gate.plan(new OneOffQuery(millfold)).toString();
        assertThat(plan).contains("order_facts").doesNotContain("Cost", "Rows", "Width");
        for (String sql : List.of("SELECT 1; SELECT 2", "ANALYZE SELECT 1", "(COSTS ON) SELECT 1", "COMMIT",
                "DELETE FROM mart.order_facts", "SELECT * FROM till.orders")) {
            assertThat(catchThrowable(() -> gate.plan(new OneOffQuery(sql)))).as(sql).isInstanceOf(GateException.class);
        }
        try (Connection connection = logins.open("plan"); Statement statement = connection.createStatement()) {
            for (String table : List.of("order_facts", "ticket_facts", "snack_facts", "access")) {
                var rows = statement.executeQuery("SELECT count(*) FROM mart." + table);
                rows.next();
                assertThat(rows.getInt(1)).as(table).isZero();
            }
        }
    }

    /** Which side of an outer join Postgres reads first depends on what it believes about rows that nobody shows it. */
    @Test
    void theOrderOfRowsSaysNothingAboutHiddenOnes() {
        assertThat(superuser().sql("""
                SELECT DISTINCT tablename FROM pg_stats s WHERE EXISTS (SELECT 1 FROM pg_policies p
                WHERE p.schemaname = s.schemaname AND p.tablename = s.tablename)""").query(String.class).list()).isEmpty();
        List<Object> millfold = order("Millfold");
        assertThat(millfold).isEqualTo(order("Old Granary"));
        assertThat(millfold.toString()).as("the numbers came back").hasSizeGreaterThan(100);
    }

    /** A fingerprint of the order in which 34,900 numbers come out of a join with rows that Coast can't see. */
    private List<Object> order(String hiddenCinema) {
        return cells(Login.COAST, """
                SELECT array_to_string(array_agg(g), ',')
                FROM (SELECT g FROM generate_series(1, 34900) g LEFT JOIN order_facts o ON (o.order_id::text)::xid = (g::text)::xid AND o.cinema = '%s') x""".formatted(hiddenCinema));
    }

    private List<Object> cells(Login login, String sql) {
        return gate.run(login, new OneOffQuery(sql)).table().rows().stream().flatMap(List::stream).toList();
    }
}
