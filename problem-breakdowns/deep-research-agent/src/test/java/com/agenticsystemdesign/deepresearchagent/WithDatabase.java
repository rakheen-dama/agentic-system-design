package com.agenticsystemdesign.deepresearchagent;

import com.agenticsystemdesign.deepresearchagent.gateway.GatewayConfig;
import com.agenticsystemdesign.deepresearchagent.gateway.ScriptedModel;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** The whole app on the scripted model and a real Postgres, with compose.yaml's image. One container for a JVM's tests. */
@SpringBootTest(properties = {"agent.model.provider=scripted", "agent.retry.base-delay=1ms", "agent.retry.max-delay=1ms"})
public abstract class WithDatabase {

    public static final String IMAGE = "postgres:18.7-alpine";
    protected static final String OWNER = "research";
    protected static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(IMAGE)
            .withDatabaseName(OWNER).withUsername(OWNER).withPassword(OWNER);

    protected ScriptedModel model;

    @DynamicPropertySource
    static void useTheContainer(DynamicPropertyRegistry settings) {
        POSTGRES.start(); // does nothing if it runs already
        settings.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        settings.add("spring.flyway.password", () -> OWNER);
    }

    @BeforeEach
    void forgetTheScript(@Autowired GatewayConfig.Models models) {
        model = (ScriptedModel) models.apply(8192);
        model.reset();
    }
}
