package com.agenticsystemdesign.supportagent.temporal;

import com.agenticsystemdesign.supportagent.AgentProperties;
import com.agenticsystemdesign.supportagent.conversation.CaseActivities;
import com.agenticsystemdesign.supportagent.conversation.CaseWorkflow;
import com.agenticsystemdesign.supportagent.conversation.CaseWorkflowImpl;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.temporal.api.workflowservice.v1.DescribeNamespaceRequest;
import io.temporal.client.WorkflowClient;
import io.temporal.worker.Worker;
import io.temporal.worker.WorkerFactory;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * The worker process: polls the case task queue and runs the case workflows and their activities (Temporal never runs
 * our code itself). Started after every bean exists, stopped before any is destroyed. {@link #kill()} is what a crashed
 * worker looks like to a case: in-flight activities time out and are retried, cached workflows are replayed from
 * history by the next worker.
 */
@Component
public class Workers implements SmartLifecycle {

    private final WorkflowClient client;
    private final ObjectProvider<CaseActivities> activities;
    private final boolean enabled;
    private final Duration startupTimeout;
    private volatile WorkerFactory factory;

    Workers(WorkflowClient client, ObjectProvider<CaseActivities> activities, AgentProperties properties) {
        this.client = client;
        this.activities = activities;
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
        Worker worker = newFactory.newWorker(CaseWorkflow.TASK_QUEUE);
        worker.registerWorkflowImplementationTypes(CaseWorkflowImpl.class);
        CaseActivities impl = activities.getIfAvailable();
        if (impl != null) {
            worker.registerActivitiesImplementations(impl);
        }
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

    /** Spring Boot starts the Temporal container but doesn't wait for it, so the workers wait for the namespace. */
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
                try {
                    Thread.sleep(500);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(ie);
                }
            }
        }
    }
}
