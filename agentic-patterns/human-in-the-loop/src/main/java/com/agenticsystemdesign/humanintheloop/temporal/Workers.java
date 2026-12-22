package com.agenticsystemdesign.humanintheloop.temporal;

import com.agenticsystemdesign.humanintheloop.desk.DeskSteps;
import com.agenticsystemdesign.humanintheloop.desk.DeskWorkflow;
import com.agenticsystemdesign.humanintheloop.desk.DeskWorkflowImpl;
import io.temporal.client.WorkflowClient;
import io.temporal.worker.Worker;
import io.temporal.worker.WorkerFactory;
import java.util.concurrent.TimeUnit;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * The worker process: it polls the desk's task queue and runs its workflows and their steps (Temporal never runs our code
 * itself). Started after every bean exists, stopped before any is destroyed. A run doesn't depend on one worker: after
 * {@link #kill()}, the next one replays its history and goes on.
 */
@Component
public class Workers implements SmartLifecycle {

    private final WorkflowClient client;
    private final Object[] steps;
    private volatile WorkerFactory factory;

    Workers(WorkflowClient client, DeskSteps.Agent agent, DeskSteps.Assess assessor, DeskSteps.Execute executor,
            DeskSteps.Records records) {
        this.client = client;
        this.steps = new Object[] {agent, assessor, executor, records};
    }

    @Override
    public synchronized void start() {
        if (factory != null && !factory.isTerminated()) {
            return;
        }
        WorkerFactory started = WorkerFactory.newInstance(client);
        Worker worker = started.newWorker(DeskWorkflow.TASK_QUEUE);
        worker.registerWorkflowImplementationTypes(DeskWorkflowImpl.class);
        worker.registerActivitiesImplementations(steps);
        started.start();
        factory = started;
    }

    /** Graceful: steps that are running finish first. */
    @Override
    public synchronized void stop() {
        end(false);
    }

    /** A crash: stops polling and interrupts what is running. {@link #start()} makes a fresh worker. */
    public synchronized void kill() {
        end(true);
    }

    private void end(boolean now) {
        if (factory == null) {
            return;
        }
        if (now) {
            factory.shutdownNow();
        } else {
            factory.shutdown();
        }
        factory.awaitTermination(10, TimeUnit.SECONDS);
        if (factory.isTerminated()) {
            factory = null; // else it is still running, and isRunning() says so
        }
    }

    @Override
    public boolean isRunning() {
        return factory != null && !factory.isTerminated();
    }
}
