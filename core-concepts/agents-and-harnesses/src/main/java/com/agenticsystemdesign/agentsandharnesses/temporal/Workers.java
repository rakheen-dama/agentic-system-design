package com.agenticsystemdesign.agentsandharnesses.temporal;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.temporal.api.workflowservice.v1.DescribeNamespaceRequest;
import io.temporal.client.WorkflowClient;
import io.temporal.worker.WorkerFactory;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * The worker process: polls the three task queues and runs our workflow and activity code (Temporal never runs our
 * code itself). Started after every bean exists, stopped before any is destroyed. {@link #kill()} is what a crashed
 * worker looks like to a run: its in-flight activities time out and are retried, and its cached workflows are
 * replayed from history by the next worker.
 */
@Component
public class Workers implements SmartLifecycle {

    private final WorkflowClient client;
    private final WorkerTopology topology;
    private final boolean enabled;
    private final Duration startupTimeout;
    private volatile WorkerFactory factory;

    Workers(WorkflowClient client, WorkerTopology topology, AgentProperties properties) {
        this.client = client;
        this.topology = topology;
        this.enabled = properties.temporal().workersEnabled();
        this.startupTimeout = properties.temporal().startupTimeout();
    }

    @Override
    public synchronized void start() {
        if (!enabled || factory != null) {
            return;
        }
        awaitNamespace();
        var newFactory = WorkerFactory.newInstance(client);
        topology.registerOn(newFactory::newWorker);
        newFactory.start();
        factory = newFactory;
    }

    /** Graceful: in-flight activities finish first. */
    @Override
    public synchronized void stop() {
        if (factory == null) {
            return;
        }
        factory.shutdown();
        factory.awaitTermination(10, TimeUnit.SECONDS);
        factory = null;
    }

    /** A crash: stop polling and interrupt in-flight work now. {@link #start()} makes a fresh worker. */
    public synchronized void kill() {
        if (factory == null) {
            return;
        }
        factory.shutdownNow();
        factory.awaitTermination(10, TimeUnit.SECONDS);
        factory = null;
    }

    @Override
    public boolean isRunning() {
        return factory != null;
    }

    /**
     * Spring Boot starts the Temporal container but doesn't wait for it (no service connection), so the workers wait
     * until the frontend answers for our namespace. The dev server creates {@code default} itself.
     */
    private void awaitNamespace() {
        var namespace = client.getOptions().getNamespace();
        var request = DescribeNamespaceRequest.newBuilder().setNamespace(namespace).build();
        var deadline = Instant.now().plus(startupTimeout);
        while (true) {
            try {
                client.getWorkflowServiceStubs().blockingStub().describeNamespace(request);
                return;
            } catch (StatusRuntimeException e) {
                if (e.getStatus().getCode() == Status.Code.UNIMPLEMENTED) {
                    return; // an in-memory test server without namespaces: it answered, so it's up
                }
                if (Instant.now().isAfter(deadline)) {
                    throw new IllegalStateException("Temporal namespace " + namespace + " not reachable within "
                            + startupTimeout, e);
                }
                pause();
            }
        }
    }

    private static void pause() {
        try {
            Thread.sleep(500);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
