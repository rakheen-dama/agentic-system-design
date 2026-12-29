package com.agenticsystemdesign.dataanalystagent.desk;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.TreeMap;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.callback.Callback;
import org.flywaydb.core.api.callback.Context;
import org.flywaydb.core.api.callback.Event;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** On an empty database, autovacuum comes by while the migrations still run. */
class FirstStartTest {

    private static final String OWNER = "saltmarsh";
    private static final Duration LONG_ENOUGH = Duration.ofMinutes(3); // a worker comes within seconds

    /**
     * V3 waits, between its grants and its ALTER TABLE, until a worker has come for a fact table. Without
     * beforeEachMigrate.sql the worker takes the table and waits for V3, and the ALTER TABLE ends in a deadlock.
     */
    @Test
    void aWorkerThatComesInTheMiddleOfV3DoesNotStopIt() {
        try (PostgreSQLContainer empty = new PostgreSQLContainer("postgres:18.7-alpine").withDatabaseName(OWNER)
                .withUsername(OWNER).withPassword(OWNER).withCommand("postgres", "-c", "autovacuum_naptime=1s",
                        "-c", "log_autovacuum_min_duration=0", "-c", "deadlock_timeout=100ms")) {
            empty.start();
            WorkerInTheMiddle worker = new WorkerInTheMiddle(empty);
            Map<String, String> placeholders = new TreeMap<>();
            for (String login : new String[] {"all", "coast", "inland", "plan", "app", "shared"}) {
                placeholders.put(login + "Password", "made-up");
            }

            Flyway.configure().dataSource(empty.getJdbcUrl(), OWNER, OWNER).placeholders(placeholders)
                    .callbacks(worker).load().migrate();

            assertThat(worker.came).isTrue();
            assertThat(worker.locked).as("fact tables that a migration has before its first statement")
                    .isEqualTo(Map.of("1", 0, "2", 0, "3", 3, "4", 0));
        }
    }

    /** Autovacuum is off, except from V3's grants on, and then only for one fact table. */
    private static final class WorkerInTheMiddle implements Callback {

        private final PostgreSQLContainer database;
        private final JdbcClient outside;
        private final Map<String, Integer> locked = new TreeMap<>();
        private boolean came;

        private WorkerInTheMiddle(PostgreSQLContainer database) {
            this.database = database;
            this.outside = JdbcClient.create(new DriverManagerDataSource(database.getJdbcUrl(), OWNER, OWNER));
            autovacuum("off");
        }

        @Override
        public void handle(Event event, Context context) {
            String version = context.getMigrationInfo().getVersion().getVersion();
            JdbcClient migration = JdbcClient.create(new SingleConnectionDataSource(context.getConnection(), true));
            if (event == Event.AFTER_EACH_MIGRATE) {
                if (version.equals("2")) {
                    onlyTicketFactsAreDue(migration);
                }
                return;
            }
            locked.computeIfAbsent(version, first -> migration.sql("""
                    SELECT count(*) FROM pg_locks WHERE pid = pg_backend_pid() AND mode = 'AccessExclusiveLock'
                    AND relation IN (to_regclass('mart.order_facts'), to_regclass('mart.ticket_facts'),
                                     to_regclass('mart.snack_facts'))""").query(Integer.class).single());
            String statement = context.getStatement().getSql();
            if (version.equals("3") && statement.startsWith("ALTER TABLE mart.ticket_facts")) {
                autovacuum("on");
                waitForAWorker();
            }
        }

        private static void onlyTicketFactsAreDue(JdbcClient migration) {
            migration.sql("""
                    DO $$ DECLARE t regclass; BEGIN
                      FOR t IN SELECT oid FROM pg_class WHERE relkind = 'r' AND oid <> 'mart.ticket_facts'::regclass
                               AND relnamespace IN ('till'::regnamespace, 'mart'::regnamespace) LOOP
                        EXECUTE format('ALTER TABLE %s SET (autovacuum_enabled = false)', t);
                      END LOOP; END $$""").update();
            migration.sql("SELECT pg_stat_force_next_flush()").query().listOfRows(); // or it hears of the rows later
        }

        /** Either it has the table and waits for V3, past its own look for a deadlock, or it was turned away. */
        private void waitForAWorker() {
            Instant end = Instant.now().plus(LONG_ENOUGH);
            while (!came) {
                boolean waits = outside.sql("""
                        SELECT EXISTS (SELECT FROM pg_locks waiting JOIN pg_stat_activity worker USING (pid)
                          JOIN pg_locks has USING (pid) JOIN pg_class held ON held.oid = has.relation
                          WHERE worker.backend_type = 'autovacuum worker' AND waiting.locktype = 'transactionid'
                          AND NOT waiting.granted AND clock_timestamp() - waiting.waitstart > interval '1 second'
                          AND has.granted AND held.relname = 'ticket_facts')""").query(Boolean.class).single();
                came = waits || database.getLogs().contains("of \"ticket_facts\" --- lock not available");
                assertThat(Instant.now()).as("no worker came for ticket_facts").isBefore(end);
                try {
                    Thread.sleep(100);
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
            }
        }

        private void autovacuum(String onOrOff) {
            outside.sql("ALTER SYSTEM SET autovacuum = " + onOrOff).update();
            outside.sql("SELECT pg_reload_conf()").query().listOfRows();
        }

        @Override
        public boolean supports(Event event, Context context) {
            return event == Event.BEFORE_EACH_MIGRATE_STATEMENT || event == Event.AFTER_EACH_MIGRATE;
        }

        @Override
        public boolean canHandleInTransaction(Event event, Context context) {
            return true;
        }

        @Override
        public String getCallbackName() {
            return "a worker in the middle of V3";
        }
    }
}
