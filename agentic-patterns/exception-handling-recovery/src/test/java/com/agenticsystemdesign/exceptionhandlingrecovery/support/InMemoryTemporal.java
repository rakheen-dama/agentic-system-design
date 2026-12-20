package com.agenticsystemdesign.exceptionhandlingrecovery.support;

import io.temporal.client.WorkflowClient;
import io.temporal.testing.TestWorkflowEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Temporal's in-memory test server in place of the dev server: the app's own worker and endpoints run against it. */
@TestConfiguration(proxyBeanMethods = false)
public class InMemoryTemporal {

    @Bean(destroyMethod = "close")
    TestWorkflowEnvironment temporalEnvironment() {
        TestWorkflowEnvironment environment = TestWorkflowEnvironment.newInstance();
        environment.start();
        return environment;
    }

    @Bean
    @Primary
    WorkflowClient inMemoryClient(TestWorkflowEnvironment environment) {
        return environment.getWorkflowClient();
    }
}
