package com.agenticsystemdesign.memory;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.memory.log.Tx;
import java.util.List;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** A login is a right, so a class asks for it by a qualifier. What a parameter is called decides nothing. */
class LoginsTest {

    record Named(@Qualifier("eraser") Tx writer) { }

    record Unnamed(Tx writer) { }

    private final ApplicationContextRunner app = new ApplicationContextRunner().withUserConfiguration(Logins.class)
            .withPropertyValues("workshop.today=2026-12-01", "workshop.database-url=jdbc:postgresql://127.0.0.1:1/x",
                    "workshop.passwords.assistant=a", "workshop.passwords.writer=b", "workshop.passwords.tidy-up=c",
                    "workshop.passwords.eraser=d");

    @Test
    void theQualifierDecidesWhichLoginAClassGets() {
        app.withBean(Named.class).run(context -> assertThat(context.getBean(Named.class).writer())
                .isSameAs(context.getBean("eraser")));
        app.withBean(Unnamed.class).run(context -> assertThat(context).getFailure()
                .hasRootCauseInstanceOf(NoSuchBeanDefinitionException.class));
    }

    /**
     * The migration makes the logins, with the application's own settings. What it stores has to be what they send, and
     * its SQL, which this server logs, never holds a password.
     */
    @Test
    void aPasswordMayHaveAnApostropheAndIsNeverInTheServersLog() {
        try (PostgreSQLContainer empty = database()) {
            startsAndLogsIn(empty);
            assertThat(empty.getLogs()).contains("create role eraser", "SCRAM-SHA-256$").doesNotContain("FAKE");
        }
    }

    /** V3 once got the passwords themselves, with their apostrophes doubled. */
    @Test
    void aDatabaseFromBeforeTheHashesStillStarts() {
        try (PostgreSQLContainer old = database()) {
            Flyway.configure().dataSource(old.getJdbcUrl(), "dunmallow", "dunmallow").placeholders(Map.of(
                    "assistantPassword", "it''s-FAKE", "writerPassword", "''FAKE", "tidyUpPassword", "FAKE''''b",
                    "eraserPassword", "\\''; --FAKE")).load().migrate();
            startsAndLogsIn(old);
        }
    }

    private static PostgreSQLContainer database() {
        PostgreSQLContainer database = new PostgreSQLContainer("postgres:18.7-alpine").withDatabaseName("dunmallow")
                .withUsername("dunmallow").withPassword("dunmallow").withCommand("postgres", "-c", "log_statement=ddl");
        database.start();
        return database;
    }

    private static void startsAndLogsIn(PostgreSQLContainer database) {
        new ApplicationContextRunner().withInitializer(new ConfigDataApplicationContextInitializer())
                .withConfiguration(AutoConfigurations.of(FlywayAutoConfiguration.class))
                .withUserConfiguration(Logins.class)
                .withPropertyValues("workshop.database-url=" + database.getJdbcUrl(), "spring.flyway.password=dunmallow",
                        "workshop.passwords.assistant=it's-FAKE", "workshop.passwords.writer='FAKE",
                        "workshop.passwords.tidy-up=FAKE''b", "workshop.passwords.eraser=\\'; --FAKE")
                .run(context -> {
                    assertThat(context.getBean(JdbcClient.class).sql("select 1").query(Integer.class).list())
                            .containsExactly(1);
                    for (String login : List.of("writer", "tidyUpLogin", "eraser")) {
                        int one = context.getBean(login, Tx.class).inTransaction("anybody", db -> db.sql("select 1")
                                .query(Integer.class).single());
                        assertThat(one).as(login).isEqualTo(1);
                    }
                });
    }
}
