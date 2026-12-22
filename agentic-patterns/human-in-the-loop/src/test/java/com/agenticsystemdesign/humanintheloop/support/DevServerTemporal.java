package com.agenticsystemdesign.humanintheloop.support;

import java.time.Duration;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

/**
 * A real Temporal server: compose.yaml's dev server, in a container. For races with a timer and for dead workers, which
 * the in-memory server can't show, and for live runs.
 */
@TestConfiguration(proxyBeanMethods = false)
public class DevServerTemporal {

    @Bean(initMethod = "start", destroyMethod = "stop")
    GenericContainer<?> temporalDevServer() {
        return new GenericContainer<>("temporalio/temporal:1.10.2")
                .withCommand("server", "start-dev", "--ip", "0.0.0.0", "--db-filename", "/home/temporal/temporal.db")
                .withExposedPorts(7233)
                .waitingFor(Wait.forSuccessfulCommand("temporal operator namespace describe --namespace default")
                        .withStartupTimeout(Duration.ofMinutes(2)));
    }

    @Bean
    DynamicPropertyRegistrar temporalTarget(GenericContainer<?> temporalDevServer) {
        return registry -> registry.add("temporal.target",
                () -> temporalDevServer.getHost() + ":" + temporalDevServer.getMappedPort(7233));
    }
}
