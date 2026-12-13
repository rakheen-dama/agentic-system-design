package com.agenticsystemdesign.agentsandharnesses.temporal;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowClientOptions;
import io.temporal.serviceclient.WorkflowServiceStubs;
import io.temporal.serviceclient.WorkflowServiceStubsOptions;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wired by hand rather than with Temporal's Spring Boot starter: the stubs (one gRPC channel to the frontend), the
 * client, and nothing hidden. Neither makes a network call when created; {@link Workers} waits for the server.
 * The workers themselves are in {@link Workers} and {@link WorkerTopology}.
 */
@Configuration(proxyBeanMethods = false)
class TemporalConfig {

    @Bean(destroyMethod = "shutdown")
    WorkflowServiceStubs temporalService(AgentProperties properties) {
        return WorkflowServiceStubs.newServiceStubs(WorkflowServiceStubsOptions.newBuilder()
                .setTarget(properties.temporal().target())
                .build());
    }

    @Bean
    WorkflowClient workflowClient(WorkflowServiceStubs service, AgentProperties properties) {
        return WorkflowClient.newInstance(service, WorkflowClientOptions.newBuilder()
                .setNamespace(properties.temporal().namespace())
                .build());
    }
}
