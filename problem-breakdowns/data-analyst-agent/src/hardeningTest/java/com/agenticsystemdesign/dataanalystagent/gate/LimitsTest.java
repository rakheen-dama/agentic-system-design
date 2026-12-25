package com.agenticsystemdesign.dataanalystagent.gate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.agenticsystemdesign.dataanalystagent.compile.OneOffQuery;
import com.agenticsystemdesign.dataanalystagent.desk.DeskProperties;
import com.agenticsystemdesign.dataanalystagent.desk.Login;
import com.agenticsystemdesign.dataanalystagent.gate.GateException.Kind;
import com.agenticsystemdesign.dataanalystagent.support.WithDatabase;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The clock and the other limits: what happens at their edges, and that no connection is left behind. */
class LimitsTest extends WithDatabase {

    private static final String ENDLESS = "SELECT count(*) FROM order_facts a, order_facts b, order_facts c";

    @Autowired private Gate gate;
    @Autowired private Watchdog watchdog;
    @Autowired private DeskProperties desk;

    /** The work and the clock may end at the same moment. Whoever has an answer must also still have the session. */
    @Test
    void aSessionIsEndedExactlyWhenItsCallerHearsTooSlow() throws Exception {
        Duration limit = Duration.ofMillis(20);
        int answered = 0;
        int tooSlow = 0;
        long aimMicros = limit.toNanos() / 1000;
        for (int round = 0; round < 150; round++) {
            try (Connection connection = logins.open("app")) {
                long workMicros = aimMicros;
                try {
                    watchdog.within(limit, connection, session -> {
                        long end = System.nanoTime() + workMicros * 1000;
                        while (System.nanoTime() < end) {
                            Thread.onSpinWait();
                        }
                        return "done";
                    });
                    answered++;
                    aimMicros += 100; // a little later next time
                    Thread.sleep(3);  // the clock's turn, if it still believes it has one
                    assertThat(connection.isValid(1)).as("round " + round).isTrue();
                } catch (GateException e) {
                    assertThat(e.kind()).isEqualTo(Kind.TOO_SLOW);
                    tooSlow++;
                    aimMicros -= 100;
                    assertGone(connection);
                }
            }
        }
        assertThat(answered).as("both sides won some rounds").isBetween(20, 130);
        assertThat(tooSlow).isBetween(20, 130);
    }

    private static void assertGone(Connection connection) throws Exception {
        for (int i = 0; i < 200 && !connection.isClosed(); i++) { // the caller may be here before the clock is through
            Thread.sleep(5);
        }
        assertThat(connection.isClosed()).isTrue();
    }

    @Test
    void noConnectionIsLeftWhateverCameBack() {
        Gate quick = new Gate(logins, watchdog, Duration.ofMillis(300));
        // Told not to look whether anybody is still there, only the watchdog's order ends it.
        String careless = "WITH s AS MATERIALIZED (SELECT set_config('client_connection_check_interval', '0', true)) "
                + ENDLESS.replace("FROM", "FROM s,");
        for (String sql : List.of("SELECT 1", "SELECT nothing", "SELECT repeat('x', 20000000)", ENDLESS, careless)) {
            for (int i = 0; i < 4; i++) { // one more than the login has connections
                Kind kind = kindOrNull(() -> quick.run(Login.COAST, new OneOffQuery(sql)));
                assertThat(kind).as(sql).isNotEqualTo(Kind.BUSY);
                awaitSessions(0);
            }
        }
        kindOrNull(() -> quick.plan(new OneOffQuery("nonsense")));
        kindOrNull(() -> quick.compare(Comparison.SHARED_LOGIN, "nonsense"));
        awaitSessions(0);
    }

    @Test
    void theFourthQuestionOfALoginIsBusyAndOtherLoginsGoOn() throws Exception {
        Gate twoSeconds = new Gate(logins, watchdog, Duration.ofSeconds(2));
        try (ExecutorService threads = Executors.newFixedThreadPool(3)) {
            List<Future<Kind>> three = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                three.add(threads.submit(() -> kindOrNull(() -> twoSeconds.run(Login.COAST, new OneOffQuery(ENDLESS)))));
            }
            awaitSessions(3);
            assertThat(kindOrNull(() -> gate.run(Login.COAST, new OneOffQuery("SELECT 1")))).isEqualTo(Kind.BUSY);
            assertThat(kindOrNull(() -> gate.run(Login.INLAND, new OneOffQuery("SELECT 1")))).isNull();
            for (Future<Kind> one : three) {
                assertThat(one.get()).isEqualTo(Kind.TOO_SLOW);
            }
        }
        awaitSessions(0);
        assertThat(kindOrNull(() -> gate.run(Login.COAST, new OneOffQuery("SELECT 1")))).isNull();
    }

    /** Rows, notices and errors: whatever Postgres sends, the app reads 5 MB of it. And Postgres itself stays up. */
    @Test
    void whatIsTooBigEndsTheQuestionAndNothingElse() {
        String started = postgresStarted();
        String aNoticeForEachRow = "SELECT count(to_tsquery('english', CASE WHEN a.g > 0 THEN 'the' END)) "
                + "FROM generate_series(1, 10000) a(g), generate_series(1, 100000) b(g)";
        String anErrorThatQuotes30Megabytes = "SELECT repeat('a', 30000000)::int";
        for (String sql : List.of("SELECT repeat('x', 6000000)", "SELECT repeat('x', 60000000)",
                "SELECT repeat('x', 900000000)", "SELECT g FROM generate_series(1, 100000000) g", aNoticeForEachRow,
                anErrorThatQuotes30Megabytes)) {
            assertThat(kindOrNull(() -> gate.run(Login.COAST, new OneOffQuery(sql)))).as(sql).isEqualTo(Kind.TOO_BIG);
        }
        assertThat(postgresStarted()).isEqualTo(started);
    }

    private static String postgresStarted() {
        return superuser().sql("SELECT backend_start::text FROM pg_stat_activity WHERE backend_type = 'checkpointer'")
                .query(String.class).single();
    }

    @Test
    void aTableHoldsTwoHundredRowsAndPlainValues() {
        assertThat(run("SELECT g FROM generate_series(1, 200) g").cutOff()).isFalse();
        Table cut = run("SELECT g FROM generate_series(1, 201) g");
        assertThat(cut.rows()).hasSize(200);
        assertThat(cut.cutOff()).isTrue();

        Table table = run("SELECT 12.50 AS money, 7 AS n, true AS yes, NULL AS nothing, date '2026-04-11' AS day, "
                + "timestamp '2026-04-11 20:30' AS at, E'a\\nb' AS \"two\nlines\", 'answer'::refcursor AS c;");
        assertThat(table.rows()).hasToString("[[12.50, 7, true, null, 2026-04-11, 2026-04-11 20:30:00, a b, answer]]");
        assertThat(table.columns().getFirst()).isEqualTo(new Column("money", "numeric"));
        assertThat(table.columns().get(6).name()).isEqualTo("two lines");
    }

    private Table run(String sql) {
        return gate.run(Login.COAST, new OneOffQuery(sql)).table();
    }

    /** A server that takes the call and says nothing: a frozen one, for instance. */
    @Test
    void aDatabaseThatDoesNotAnswerIsAwayAfterFiveSeconds() throws Exception {
        try (ServerSocket silent = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            String url = "jdbc:postgresql://127.0.0.1:" + silent.getLocalPort() + "/saltmarsh";
            Logins nowhere = new Logins(new DeskProperties(desk.today(), url, desk.passwords()));
            Gate frozen = new Gate(nowhere, watchdog);
            assertThat(assertTimeoutPreemptively(Duration.ofSeconds(7),
                    () -> kindOrNull(() -> frozen.run(Login.ALL, new OneOffQuery("SELECT 1"))))).isEqualTo(Kind.AWAY);
        }
    }

    /** The app is gone, watchdog included, and its query was a long one: Postgres notices by itself. */
    @Test
    void aQueryDoesNotOutliveACrashOfTheApp() throws Exception {
        Connection connection = logins.open(Login.COAST);
        Thread query = Thread.startVirtualThread(() -> {
            try (var statement = connection.createStatement()) {
                statement.execute(ENDLESS);
            } catch (SQLException e) {
                // the connection is gone: that is the test
            }
        });
        awaitSessions(1);
        Thread.sleep(300);
        connection.abort(Runnable::run); // what the operating system does with the sockets of a dead process
        query.join();
        awaitSessions(0);
    }

    private static Kind kindOrNull(Callable<?> question) {
        GateException e = catchThrowableOfType(GateException.class, question::call);
        return e == null ? null : e.kind();
    }

    /** Sessions of the logins that questions run under, once Postgres has caught up. */
    private static void awaitSessions(int expected) {
        long now = -1;
        for (int i = 0; i < 100 && now != expected; i++) {
            now = superuser().sql("""
                    SELECT count(*) FROM pg_stat_activity
                    WHERE usename IN ('desk_all', 'desk_coast', 'desk_inland', 'desk_plan', 'desk_shared')""")
                    .query(Long.class).single();
            if (now != expected) {
                try {
                    Thread.sleep(50);
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
            }
        }
        assertThat(now).as("open sessions").isEqualTo(expected);
    }
}
