package com.agenticsystemdesign.incidentinvestigationagent.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Postgres in a container, with compose.yaml's image tag and credentials. */
@TestConfiguration(proxyBeanMethods = false)
public class PostgresContainer {

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgres() {
        return new PostgreSQLContainer(DockerImageName.parse("postgres:18.7-alpine")
                .asCompatibleSubstituteFor("postgres"))
                .withDatabaseName("incidents").withUsername("incidents").withPassword("incidents");
    }
}
