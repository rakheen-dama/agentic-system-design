package com.agenticsystemdesign.personalassistant.temporal;

import com.agenticsystemdesign.personalassistant.AgentProperties;
import com.agenticsystemdesign.personalassistant.broker.BrokerActivities;
import com.agenticsystemdesign.personalassistant.cell.Cell;
import com.agenticsystemdesign.personalassistant.cell.CellComponent;
import com.agenticsystemdesign.personalassistant.cell.CellRegistry;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.temporal.api.workflowservice.v1.DescribeNamespaceRequest;
import io.temporal.client.WorkflowClient;
import io.temporal.worker.Worker;
import io.temporal.worker.WorkerFactory;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * The worker processes, one per cell plus one for the trusted plane:
 * <ul>
 *   <li>{@code cell-<user>}: the user's conversation, task and memory workflows, and activities built from the
 *       user's {@link Cell} only (its database role, its broker session). Laptop stand-in for the worker inside the
 *       user's VM: here every cell's worker is a separate {@link WorkerFactory} in one JVM;</li>
 *   <li>{@code broker}: the executor ({@link BrokerActivities}): the only code that sends anything with the vault's credentials.</li>
 * </ul>
 * A cell opened while running (a user provisioned later) gets its worker then. {@link #kill()} is a crash: in-flight
 * activities time out and are retried, workflows are replayed from history by the next worker.
 */
@Component
public class Workers implements SmartLifecycle {

    private final WorkflowClient client;
    private final CellRegistry cells;
    private final ObjectProvider<CellComponent> components;
    private final ObjectProvider<BrokerActivities> broker;
    private final boolean enabled;
    private final Duration startupTimeout;
    private final Map<String, WorkerFactory> factories = new ConcurrentHashMap<>();
    private volatile boolean running;

    Workers(WorkflowClient client, CellRegistry cells, ObjectProvider<CellComponent> components,
            ObjectProvider<BrokerActivities> broker, AgentProperties properties) {
        this.client = client;
        this.cells = cells;
        this.components = components;
        this.broker = broker;
        this.enabled = properties.temporal().workersEnabled();
        this.startupTimeout = properties.temporal().startupTimeout();
        cells.onOpen(this::startCell);
    }

    @Override
    public synchronized void start() {
        if (!enabled || running) {
            return;
        }
        awaitNamespace();
        running = true;
        BrokerActivities executor = broker.getIfAvailable();
        if (executor != null) {
            var factory = WorkerFactory.newInstance(client);
            factory.newWorker(BrokerActivities.TASK_QUEUE).registerActivitiesImplementations(executor);
            factory.start();
            factories.put(BrokerActivities.TASK_QUEUE, factory);
        }
        for (String userId : cells.users()) {
            startCell(cells.cell(userId)); // opening a cell the first time calls startCell itself; this is a no-op then
        }
    }

    /** The cell's worker, if the workers run and it has none yet. */
    public synchronized void startCell(Cell cell) {
        if (!running || factories.containsKey(cell.taskQueue())) {
            return;
        }
        List<CellComponent> parts = components.orderedStream().toList();
        List<Class<?>> workflows = parts.stream().flatMap(p -> p.workflowTypes().stream()).toList();
        List<Object> activities = parts.stream().flatMap(p -> p.activitiesFor(cell).stream()).toList();
        if (workflows.isEmpty() && activities.isEmpty()) {
            return;
        }
        var factory = WorkerFactory.newInstance(client);
        Worker worker = factory.newWorker(cell.taskQueue());
        if (!workflows.isEmpty()) {
            worker.registerWorkflowImplementationTypes(workflows.toArray(Class<?>[]::new));
        }
        if (!activities.isEmpty()) {
            worker.registerActivitiesImplementations(activities.toArray());
        }
        factory.start();
        factories.put(cell.taskQueue(), factory);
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
        factories.values().forEach(how);
        factories.values().forEach(f -> f.awaitTermination(10, TimeUnit.SECONDS));
        factories.clear();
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
