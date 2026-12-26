package com.agenticsystemdesign.personalassistant.cell;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.personalassistant.support.AssistantTestSupport;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** SQL text ends up in errors and in the server's log. The password of a user's login is never in it. */
class CellPasswordTest extends AssistantTestSupport {

    @Autowired PostgreSQLContainer postgres;

    @Test
    void theServersLogNeverSeesTheUsersPassword() throws InterruptedException {
        logStatements("alter system set log_statement = 'ddl'", "ddl");
        try {
            Cell cell = cellOf(newUser()); // it could log in, or there were no cell

            String role = cell.jdbc().sql("select current_user").query(String.class).single();
            String password = control.sql("select db_password from cells where db_role = :r").param("r", role)
                    .query(String.class).single();
            String log = postgres.getLogs();
            assertThat(log).contains("create role " + role).contains("SCRAM-SHA-256$");
            assertThat(log).doesNotContain(password);
        } finally {
            logStatements("alter system reset log_statement", "none");
        }
    }

    private void logStatements(String change, String expected) throws InterruptedException {
        control.sql(change).update();
        control.sql("select pg_reload_conf()").query(Boolean.class).single();
        for (int i = 0; i < 100 && !control.sql("show log_statement").query(String.class).single().equals(expected); i++) {
            TimeUnit.MILLISECONDS.sleep(50); // the server reads its settings again in its own time
        }
        assertThat(control.sql("show log_statement").query(String.class).single()).isEqualTo(expected);
    }
}
