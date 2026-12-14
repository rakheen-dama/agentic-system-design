package com.agenticsystemdesign.incidentinvestigationagent.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;

/**
 * A real Temporal server: the dev server in a container ({@link TemporalDevServer}), reached through the app's own
 * client and workers as the compose service is. For live runs (real time, no time skipping) and the restart test (the
 * in-memory server never moves a dead worker's tasks to a new one).
 */
@TestConfiguration(proxyBeanMethods = false)
public class DevServerTemporal {

    @Bean(destroyMethod = "close")
    TemporalDevServer temporalDevServer() {
        var server = new TemporalDevServer();
        server.start();
        return server;
    }

    @Bean
    DynamicPropertyRegistrar temporalTarget(TemporalDevServer server) {
        return registry -> registry.add("agent.temporal.target", server::target);
    }
}
