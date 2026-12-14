package com.agenticsystemdesign.personalassistant.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Postgres with pgvector in a container, with compose.yaml's image tag and superuser: the control database, and the
 * server every test user's database is created on.
 */
@TestConfiguration(proxyBeanMethods = false)
public class PostgresContainer {

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgres() {
        return new PostgreSQLContainer(DockerImageName.parse("pgvector/pgvector:0.8.7-pg18")
                .asCompatibleSubstituteFor("postgres"))
                .withDatabaseName("assistant").withUsername("assistant").withPassword("assistant");
    }
}
