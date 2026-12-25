package com.agenticsystemdesign.dataanalystagent.support;

import com.agenticsystemdesign.dataanalystagent.desk.Login;
import com.agenticsystemdesign.dataanalystagent.gate.Logins;
import com.agenticsystemdesign.dataanalystagent.gateway.ScriptedModel;
import com.github.dockerjava.api.model.Ulimit;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The whole app on the scripted model and a real Postgres, with compose.yaml's image and limits. There is one container
 * for all test classes of a JVM, and it is seeded once: a test leaves the data as it was.
 */
@SpringBootTest(properties = {"agent.model.provider=scripted", "agent.retry.base-delay=1ms",
        "agent.retry.max-delay=1ms"})
public abstract class WithDatabase {

    private static final String OWNER = "saltmarsh";
    private static final long GIGABYTE = 1L << 30;
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-alpine")
            .withDatabaseName(OWNER).withUsername(OWNER).withPassword(OWNER)
            .withCreateContainerCmdModifier(container -> container.getHostConfig().withMemory(3 * GIGABYTE)
                    .withUlimits(List.of(new Ulimit("data", 209_715_200L, 209_715_200L))));

    /** Null in a live test: there the model is a real one. */
    @Autowired(required = false) protected ScriptedModel model;
    @Autowired protected Logins logins;

    @DynamicPropertySource
    static void useTheContainer(DynamicPropertyRegistry settings) {
        POSTGRES.start(); // does nothing if it runs already
        settings.add("desk.database-url", POSTGRES::getJdbcUrl);
        settings.add("spring.flyway.password", () -> OWNER);
    }

    @BeforeEach
    void forgetTheScript() {
        if (model != null) {
            model.reset();
        }
    }

    /** The one value that a statement of the test's own returns to this login. */
    protected <T> T one(Login login, String sql, Class<T> type) throws SQLException {
        try (Connection connection = logins.open(login)) {
            return JdbcClient.create(new SingleConnectionDataSource(connection, true)).sql(sql).query(type).single();
        }
    }

    /** Past every policy: for what a test has to know and no login of the app may see. */
    protected static JdbcClient superuser() {
        return JdbcClient.create(new DriverManagerDataSource(POSTGRES.getJdbcUrl(), OWNER, OWNER));
    }

    /** The same, for queries that name the tills' tables without their schema. */
    protected static JdbcClient tills() {
        return JdbcClient.create(new DriverManagerDataSource(POSTGRES.getJdbcUrl() + "&currentSchema=till", OWNER, OWNER));
    }
}
