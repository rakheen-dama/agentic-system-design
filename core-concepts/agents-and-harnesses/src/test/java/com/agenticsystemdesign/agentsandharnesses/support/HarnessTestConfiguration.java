package com.agenticsystemdesign.agentsandharnesses.support;

import com.agenticsystemdesign.agentsandharnesses.publish.ChangeActivitiesImpl;
import com.agenticsystemdesign.agentsandharnesses.sandbox.DockerSandbox;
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

    /** The model every core test talks to (the app selects none with {@code agent.model.provider=scripted}). */
    @Bean
    @Primary
    ScriptedModel scriptedModel() {
        return new ScriptedModel();
    }

    /** The real Docker sandbox, with an outage a test can switch on. */
    @Bean
    @Primary
    SandboxOutage sandboxOutage(DockerSandbox docker) {
        return new SandboxOutage(docker);
    }

    /** The real change activities on the workers, with a publish crash a test can arm. */
    @Bean
    @Primary
    PublishCrash publishCrash(ChangeActivitiesImpl changes) {
        return new PublishCrash(changes);
    }
}
