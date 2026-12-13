package com.agenticsystemdesign.agentsandharnesses.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;

/**
 * A real Temporal server: the dev server in a container ({@link TemporalDevServer}), which the app reaches through
 * its own client and workers, exactly as it reaches the compose service ({@code agent.temporal.target}).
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
