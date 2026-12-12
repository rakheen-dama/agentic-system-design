package com.agenticsystemdesign.agentsandharnesses.support;

import io.temporal.client.WorkflowClient;
import io.temporal.testing.TestWorkflowEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * The infrastructure the core tests run on: Postgres in a container with compose.yaml's image tag, and Temporal's
 * in-memory test server (time skipping) in place of the dev server. The app's own {@code Workers} run against the
 * test server's client, so a test can kill and restart them exactly as a crash would.
 */
@TestConfiguration(proxyBeanMethods = false)
public class HarnessTestConfiguration {

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgres() {
        return new PostgreSQLContainer(DockerImageName.parse("postgres:18.7-alpine"))
                .withDatabaseName("harness").withUsername("harness").withPassword("harness");
    }

    @Bean(destroyMethod = "close")
    TestWorkflowEnvironment temporalTestEnvironment() {
        var environment = TestWorkflowEnvironment.newInstance();
        environment.start();
        return environment;
    }

    /** Replaces the dev-server client, so the app's workers and controllers talk to the test server. */
    @Bean
    @Primary
    WorkflowClient testWorkflowClient(TestWorkflowEnvironment environment) {
        return environment.getWorkflowClient();
    }

    /** Wins over whatever adapter the gateway selects, and over the skeleton's fallback. */
    @Bean
    @Primary
    ScriptedModel scriptedModel() {
        return new ScriptedModel();
    }
}
