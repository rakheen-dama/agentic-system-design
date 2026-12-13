package com.agenticsystemdesign.agentsandharnesses.support;

import io.temporal.client.WorkflowClient;
import io.temporal.testing.TestWorkflowEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Temporal's in-memory test server, with time skipping, in place of the dev server. The app's own {@code Workers}
 * run against its client. It can't move a dead worker's sticky tasks to a new worker, so tests that restart the
 * workers use {@link DevServerTemporal}.
 */
@TestConfiguration(proxyBeanMethods = false)
public class InMemoryTemporal {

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
}
