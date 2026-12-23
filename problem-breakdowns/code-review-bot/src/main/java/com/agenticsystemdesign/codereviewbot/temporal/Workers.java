package com.agenticsystemdesign.codereviewbot.temporal;

import com.agenticsystemdesign.codereviewbot.AgentProperties;
import com.agenticsystemdesign.codereviewbot.evals.EvalActivities;
import com.agenticsystemdesign.codereviewbot.evals.EvalWorkflowImpl;
import com.agenticsystemdesign.codereviewbot.review.PublishActivities;
import com.agenticsystemdesign.codereviewbot.review.ReviewActivities;
import com.agenticsystemdesign.codereviewbot.review.ReviewWorkflow;
import com.agenticsystemdesign.codereviewbot.review.ReviewWorkflowImpl;
import com.agenticsystemdesign.codereviewbot.sandbox.ExperimentActivities;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.temporal.api.workflowservice.v1.DescribeNamespaceRequest;
import io.temporal.client.WorkflowClient;
import io.temporal.worker.Worker;
import io.temporal.worker.WorkerFactory;
import io.temporal.worker.WorkerOptions;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * The worker process: the review workflow and its activities, on the queue {@code reviews}. Requests wait in that queue
 * while every slot is busy. Beside it, on the queue {@code sandbox}, the only worker that runs repository code: it takes
 * no database or model credential with it, so production can put it on hosts of its own.
 *
 * <p>{@link #kill()} is a crash: in-flight activities time out and are retried, workflows are replayed from history by
 * the next worker.
 */
@Component
public class Workers implements SmartLifecycle {

    private final WorkflowClient client;
    private final ReviewActivities review;
    private final PublishActivities publish;
    private final ExperimentActivities experiments;
    private final EvalActivities evals;
    private final boolean sandboxEnabled;
    private final boolean enabled;
    private final Duration startupTimeout;
    private final WorkerOptions options;
    private WorkerFactory factory;
    private volatile boolean running;

    Workers(WorkflowClient client, ReviewActivities review, PublishActivities publish,
            ExperimentActivities experiments, EvalActivities evals, AgentProperties properties) {
        this.client = client;
        this.review = review;
        this.publish = publish;
        this.experiments = experiments;
        this.evals = evals;
        this.sandboxEnabled = properties.sandbox().workerEnabled();
        this.enabled = properties.temporal().workersEnabled();
        this.startupTimeout = properties.temporal().startupTimeout();
        this.options = WorkerOptions.newBuilder()
                .setMaxHeartbeatThrottleInterval(properties.temporal().heartbeatThrottle()).build();
    }

    @Override
    public synchronized void start() {
        if (!enabled || running) {
            return;
        }
        awaitNamespace();
        factory = WorkerFactory.newInstance(client);
        Worker worker = factory.newWorker(ReviewWorkflow.TASK_QUEUE, options);
        worker.registerWorkflowImplementationTypes(ReviewWorkflowImpl.class, EvalWorkflowImpl.class);
        worker.registerActivitiesImplementations(review, publish, evals);
        if (sandboxEnabled) {
            factory.newWorker(ExperimentActivities.TASK_QUEUE, options).registerActivitiesImplementations(experiments);
        }
        factory.start();
        running = true;
    }

    /** Graceful: in-flight activities finish first. */
    @Override
    public synchronized void stop() {
        shutdown(WorkerFactory::shutdown);
    }

    /** A crash: stop polling and interrupt in-flight work now. {@link #start()} makes fresh workers. */
    public synchronized void kill() {
        shutdown(WorkerFactory::shutdownNow);
    }

    /**
     * Forgets the factory only once it has terminated: a later {@link #start()} must never make a second set of
     * workers beside one still polling. Past the wait, in-flight work is interrupted; if even that doesn't end it,
     * the factory is kept (and still counts as running) and the timeout is reported.
     */
    private void shutdown(Consumer<WorkerFactory> how) {
        if (factory != null) {
            how.accept(factory);
            factory.awaitTermination(10, TimeUnit.SECONDS);
            if (!factory.isTerminated()) {
                factory.shutdownNow();
                factory.awaitTermination(10, TimeUnit.SECONDS);
            }
            if (!factory.isTerminated()) {
                throw new IllegalStateException("Temporal workers did not stop within 20 s; kept, not replaced");
            }
            factory = null;
        }
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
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
