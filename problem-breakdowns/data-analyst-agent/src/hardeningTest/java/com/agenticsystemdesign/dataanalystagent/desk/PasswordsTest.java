package com.agenticsystemdesign.dataanalystagent.desk;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.dataanalystagent.gate.Logins;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.Map;
import java.util.TreeMap;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** V3 makes the logins. SQL text ends up in errors and in the server's log, so no password is ever in it. */
class PasswordsTest {

    private static final String OWNER = "saltmarsh";

    @Test
    void aPasswordMayHaveAnApostropheAndIsNeverInTheServersLog() {
        try (PostgreSQLContainer empty = database()) {
            startsAndLogsIn(empty, "ab'FAKE-");
            assertThat(empty.getLogs()).contains("CREATE ROLE desk_shared", "SCRAM-SHA-256$").doesNotContain("FAKE");
        }
    }

    /** V3 once got the passwords themselves, and beforeEachMigrate.sql wasn't there. Nothing is migrated again. */
    @Test
    void aDatabaseFromBeforeTheHashesStillStarts() {
        try (PostgreSQLContainer old = database()) {
            Map<String, String> placeholders = new TreeMap<>();
            passwords("FAKE-").forEach((name, password) -> placeholders.put(name + "Password", password));
            Flyway.configure().dataSource(old.getJdbcUrl(), OWNER, OWNER).placeholders(placeholders)
                    .skipDefaultCallbacks(true).load().migrate();
            JdbcClient owner = JdbcClient.create(new DriverManagerDataSource(old.getJdbcUrl(), OWNER, OWNER));
            var history = owner.sql("SELECT * FROM flyway_schema_history ORDER BY installed_rank");
            var before = history.query().listOfRows();
            startsAndLogsIn(old, "FAKE-");
            assertThat(history.query().listOfRows()).hasSize(4).isEqualTo(before);
        }
    }

    private static PostgreSQLContainer database() {
        PostgreSQLContainer database = new PostgreSQLContainer("postgres:18.7-alpine").withDatabaseName(OWNER)
                .withUsername(OWNER).withPassword(OWNER).withCommand("postgres", "-c", "log_statement=ddl");
        database.start();
        return database;
    }

    private static Map<String, String> passwords(String start) {
        Map<String, String> passwords = new TreeMap<>();
        for (String name : new String[] {"all", "coast", "inland", "plan", "app", "shared"}) {
            passwords.put(name, start + name);
        }
        return passwords;
    }

    /** With the application's own settings. */
    private static void startsAndLogsIn(PostgreSQLContainer database, String start) {
        Map<String, String> passwords = passwords(start);
        new ApplicationContextRunner().withInitializer(new ConfigDataApplicationContextInitializer())
                .withConfiguration(AutoConfigurations.of(FlywayAutoConfiguration.class))
                .withUserConfiguration(DeskConfig.class, Logins.class)
                .withPropertyValues("desk.database-url=" + database.getJdbcUrl(), "spring.flyway.password=" + OWNER)
                .withPropertyValues(passwords.entrySet().stream()
                        .map(one -> "desk.passwords." + one.getKey() + "=" + one.getValue()).toArray(String[]::new))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(Films.class).titles()).hasSize(7);
                    for (Map.Entry<String, String> one : passwords.entrySet()) {
                        try (Connection login = DriverManager.getConnection(database.getJdbcUrl(), "desk_" + one.getKey(),
                                one.getValue())) {
                            assertThat(login.isValid(5)).as(one.getKey()).isTrue();
                        }
                    }
                });
    }
}
