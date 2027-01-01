package com.agenticsystemdesign.deepresearchagent.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.agenticsystemdesign.deepresearchagent.Recorded;
import com.agenticsystemdesign.deepresearchagent.WithDatabase;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PasswordUtil;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;

/**
 * What the ledger refuses, tried with the app's own login on a migrated database: each attempt alone, on a fresh copy
 * with two finished questions and one that isn't.
 */
class AttemptsTest {

    private static final JsonNode ATTEMPTS = Recorded.read("/attempts.json");
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(WithDatabase.IMAGE)
            .withDatabaseName("postgres").withUsername("owner").withPassword("owner");

    @BeforeAll
    static void migrateAndFinishTwoQuestions() throws SQLException {
        POSTGRES.start();
        run("postgres", "owner", "create database seed");
        Flyway.configure().dataSource(url("seed"), "owner", "owner")
                .placeholders(Map.of("appPassword", PasswordUtil.encodeScramSha256("app".toCharArray()))).load().migrate();
        for (JsonNode statement : ATTEMPTS.path("seed")) {
            run("seed", "app", statement.asString());
        }
    }

    @BeforeEach
    void aFreshCopy() throws SQLException {
        run("postgres", "owner", "drop database if exists t with (force)");
        run("postgres", "owner", "create database t template seed");
    }

    @Test
    void everyAttemptOnWhatWasWrittenIsRefusedForItsOwnReason() throws SQLException {
        for (JsonNode attempt : ATTEMPTS.path("refused")) {
            aFreshCopy();
            Throwable refused = catchThrowable(() -> run("t", "app", attempt.path("sql").asString()));
            assertThat(refused).as(attempt.path("what").asString()).isInstanceOf(SQLException.class)
                    .hasMessageContaining(attempt.path("why").asString());
        }
        assertThat(ATTEMPTS.path("refused")).hasSize(49);
    }

    /** A wrong judgement that its own row doesn't show, for one: that a copy doesn't count is the promise of Sources. */
    @Test
    void whatTheDatabaseCannotKnowIsTaken() throws SQLException {
        for (JsonNode taken : ATTEMPTS.path("taken")) {
            aFreshCopy();
            assertThatCode(() -> run("t", "app", taken.path("sql").asString())).as(taken.path("what").asString())
                    .doesNotThrowAnyException();
        }
    }

    @Test
    void whileOneConnectionClosesAQuestionAnotherCanAddNothingToIt() throws SQLException {
        String add = "insert into search values (1, 3, 1, 'moths', 0)";
        try (Connection first = connect("t", "app"); Statement closing = first.createStatement()) {
            first.setAutoCommit(false);
            closing.execute("insert into result values (1, 3, 'RUN_LIMIT')");
            assertThat(catchThrowable(() -> run("t", "app", add))).as("before the commit")
                    .hasMessageContaining("nothing is added to a search afterwards");
            first.commit();
            assertThat(catchThrowable(() -> run("t", "app", add))).as("after it")
                    .hasMessageContaining("nothing is added to a search afterwards");
        }
    }

    private static void run(String database, String login, String sql) throws SQLException {
        try (Connection connection = connect(database, login); Statement statement = connection.createStatement()) {
            statement.execute(sql);
            while (statement.getMoreResults() || statement.getUpdateCount() != -1) {
                // the next statement's result: an error of a later one shows only here
            }
        }
    }

    private static Connection connect(String database, String login) throws SQLException {
        return DriverManager.getConnection(url(database), login, login);
    }

    private static String url(String database) {
        return "jdbc:postgresql://%s:%d/%s".formatted(POSTGRES.getHost(), POSTGRES.getFirstMappedPort(), database);
    }
}
