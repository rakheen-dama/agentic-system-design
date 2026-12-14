package com.agenticsystemdesign.incidentinvestigationagent.temporal;

import com.agenticsystemdesign.incidentinvestigationagent.AgentProperties;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.InvestigationActivities;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.InvestigationWorkflow;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.InvestigationWorkflowImpl;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.LeadWorkflowImpl;
import com.agenticsystemdesign.incidentinvestigationagent.notify.NotifyActivities;
import com.agenticsystemdesign.incidentinvestigationagent.sandbox.SandboxActivities;
import com.agenticsystemdesign.incidentinvestigationagent.verify.VerifyActivities;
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
 * The worker processes, one factory:
 * <ul>
 *   <li>{@code investigations}: the investigation and lead workflows, and the investigation, verify and notify
 *       activities. It holds the sources' READ credential and nothing that writes to production;</li>
 *   <li>{@code sandbox}: the experiment, the only worker with Docker ({@code agent.sandbox.worker-enabled}).
 *       Production runs it on separate hosts.</li>
 * </ul>
 * {@link #kill()} is a crash: in-flight activities time out and are retried, workflows are replayed from history by
 * the next worker.
 */
@Component
public class Workers implements SmartLifecycle {

    private final WorkflowClient client;
    private final InvestigationActivities investigation;
    private final VerifyActivities verify;
    private final NotifyActivities notify;
    private final SandboxActivities sandbox;
    private final boolean enabled;
    private final boolean sandboxEnabled;
    private final Duration startupTimeout;
    private final WorkerOptions options;
    private WorkerFactory factory;
    private volatile boolean running;

    Workers(WorkflowClient client, InvestigationActivities investigation, VerifyActivities verify,
            NotifyActivities notify, SandboxActivities sandbox, AgentProperties properties) {
        this.client = client;
        this.investigation = investigation;
        this.verify = verify;
        this.notify = notify;
        this.sandbox = sandbox;
        this.enabled = properties.temporal().workersEnabled();
        this.sandboxEnabled = properties.sandbox().workerEnabled();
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
        Worker main = factory.newWorker(InvestigationWorkflow.TASK_QUEUE, options);
        main.registerWorkflowImplementationTypes(InvestigationWorkflowImpl.class, LeadWorkflowImpl.class);
        main.registerActivitiesImplementations(investigation, verify, notify);
        if (sandboxEnabled) {
            factory.newWorker(SandboxActivities.TASK_QUEUE, options).registerActivitiesImplementations(sandbox);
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

    private void shutdown(Consumer<WorkerFactory> how) {
        if (factory != null) {
            how.accept(factory);
            factory.awaitTermination(10, TimeUnit.SECONDS);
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
