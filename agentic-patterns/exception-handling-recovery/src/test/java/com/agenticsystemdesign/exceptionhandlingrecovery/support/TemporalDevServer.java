package com.agenticsystemdesign.exceptionhandlingrecovery.support;

import java.time.Duration;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

/**
 * A real Temporal server, the image of compose.yaml in a container of its own. The in-memory test server never hands a
 * dead worker's tasks to a new one, so a test about a crash needs this one.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TemporalDevServer {

    private static final int GRPC = 7233;

    @Bean(initMethod = "start", destroyMethod = "stop")
    GenericContainer<?> temporalServer() {
        return new GenericContainer<>(DockerImageName.parse("temporalio/temporal:1.10.2"))
                .withCommand("server", "start-dev", "--ip", "0.0.0.0")
                .withExposedPorts(GRPC)
                // The CLI prints its addresses once the server is up; Workers then waits for the namespace.
                .waitingFor(Wait.forLogMessage(".*Temporal Server:.*", 1).withStartupTimeout(Duration.ofMinutes(1)));
    }

    @Bean
    DynamicPropertyRegistrar temporalTarget(GenericContainer<?> temporalServer) {
        return registry -> registry.add("agent.temporal.target",
                () -> temporalServer.getHost() + ":" + temporalServer.getMappedPort(GRPC));
    }
}
