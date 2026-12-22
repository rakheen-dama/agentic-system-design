package com.agenticsystemdesign.exceptionhandlingrecovery.temporal;

import com.agenticsystemdesign.exceptionhandlingrecovery.plan.PlanActivities;
import com.agenticsystemdesign.exceptionhandlingrecovery.plan.PlanWorkflow;
import com.agenticsystemdesign.exceptionhandlingrecovery.plan.PlanWorkflowImpl;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.temporal.api.workflowservice.v1.DescribeNamespaceRequest;
import io.temporal.client.WorkflowClient;
import io.temporal.worker.Worker;
import io.temporal.worker.WorkerFactory;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/** The worker that runs plans: workflows and activities on one queue, started and stopped with the app. */
@Component
public class Workers implements SmartLifecycle {

    private final WorkflowClient client;
    private final PlanActivities activities;
    private final Duration startupTimeout;
    private WorkerFactory factory;

    Workers(WorkflowClient client, PlanActivities activities,
            @Value("${agent.temporal.startup-timeout}") Duration startupTimeout) {
        this.client = client;
        this.activities = activities;
        this.startupTimeout = startupTimeout;
    }

    @Override
    public synchronized void start() {
        if (factory != null) {
            return;
        }
        awaitServer();
        factory = WorkerFactory.newInstance(client);
        Worker worker = factory.newWorker(PlanWorkflow.TASK_QUEUE);
        worker.registerWorkflowImplementationTypes(PlanWorkflowImpl.class);
        worker.registerActivitiesImplementations(activities);
        factory.start();
    }

    /** Graceful: calls on their way get ten seconds to finish. */
    @Override
    public synchronized void stop() {
        shutdown(WorkerFactory::shutdown);
    }

    /** A crash, for tests: stop polling and interrupt what is running. {@link #start()} makes a new worker. */
    public synchronized void kill() {
        shutdown(WorkerFactory::shutdownNow);
    }

    /** Forgets the factory only once it has ended: two workers in one process would hide what a crash does. */
    private void shutdown(Consumer<WorkerFactory> how) {
        if (factory == null) {
            return;
        }
        how.accept(factory);
        factory.awaitTermination(10, TimeUnit.SECONDS);
        if (!factory.isTerminated()) {
            factory.shutdownNow();
            factory.awaitTermination(10, TimeUnit.SECONDS);
        }
        if (!factory.isTerminated()) {
            throw new IllegalStateException("the Temporal worker did not stop within 20 s; kept, not replaced");
        }
        factory = null;
    }

    @Override
    public synchronized boolean isRunning() {
        return factory != null;
    }

    /** Docker Compose starts the server but doesn't wait for it, so the worker does. */
    private void awaitServer() {
        var request = DescribeNamespaceRequest.newBuilder().setNamespace(client.getOptions().getNamespace()).build();
        Instant deadline = Instant.now().plus(startupTimeout);
        while (true) {
            try {
                client.getWorkflowServiceStubs().blockingStub().describeNamespace(request);
                return;
            } catch (StatusRuntimeException e) {
                if (e.getStatus().getCode() == Status.Code.UNIMPLEMENTED) {
                    return; // the in-memory test server has no namespaces: it answered, so it is up
                }
                if (Instant.now().isAfter(deadline)) {
                    throw new IllegalStateException("Temporal not reachable within " + startupTimeout, e);
                }
            }
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
    }
}
