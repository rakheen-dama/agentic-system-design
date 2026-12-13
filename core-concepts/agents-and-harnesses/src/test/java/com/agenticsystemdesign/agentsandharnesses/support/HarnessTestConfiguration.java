package com.agenticsystemdesign.agentsandharnesses.support;

import com.agenticsystemdesign.agentsandharnesses.publish.ChangeActivitiesImpl;
import com.agenticsystemdesign.agentsandharnesses.sandbox.DockerSandbox;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * What every app-level test runs on, whichever Temporal it uses ({@link InMemoryTemporal} or
 * {@link DevServerTemporal}): Postgres in a container with compose.yaml's image tag, the scripted model, and the real
 * change activities with a publish crash a test can arm.
 */
@TestConfiguration(proxyBeanMethods = false)
public class HarnessTestConfiguration {

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgres() {
        return new PostgreSQLContainer(DockerImageName.parse("postgres:18.7-alpine"))
                .withDatabaseName("harness").withUsername("harness").withPassword("harness");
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
