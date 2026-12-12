package com.agenticsystemdesign.agentsandharnesses.worker;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.agent.AgentLoop;
import com.agenticsystemdesign.agentsandharnesses.agent.SimulatedCrash;
import com.agenticsystemdesign.agentsandharnesses.sandbox.Sandbox;
import com.agenticsystemdesign.agentsandharnesses.task.Task;
import com.agenticsystemdesign.agentsandharnesses.task.TaskStore;
import java.time.Duration;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One worker: claim a task (with a lease), keep the lease alive with a heartbeat while the loop runs, let go when
 * the loop finishes or pauses. A worker that dies stops heartbeating; its lease runs out and the reaper puts the
 * task back in the queue for another worker.
 */
public class Worker {

    private static final Logger log = LoggerFactory.getLogger("harness");

    private final String name;
    private final AgentLoop loop;
    private final TaskStore tasks;
    private final Duration lease;
    private final Duration heartbeat;
    private final Sandbox sandbox;

    public Worker(String name, AgentLoop loop, TaskStore tasks, Sandbox sandbox, AgentProperties.Workers config) {
        this.name = name;
        this.loop = loop;
        this.tasks = tasks;
        this.sandbox = sandbox;
        this.lease = config.lease();
        this.heartbeat = config.heartbeat();
    }

    public String name() {
        return name;
    }

    /** Claims the oldest queued task and works on it. Empty when there was nothing to do. */
    public Optional<AgentLoop.Outcome> runOnce() {
        return tasks.claimNext(name, lease).map(this::work);
    }

    /** Claims one particular queued task (tests and the suite). */
    public Optional<AgentLoop.Outcome> runTask(String taskId) {
        return tasks.claim(taskId, name, lease).map(this::work);
    }

    private AgentLoop.Outcome work(Task task) {
        log.info("{} claimed {} (attempt {})", name, task.id(), task.attempt());
        // The heartbeat starts first, so a slow cleanup below can't let the lease run out (found by review).
        Thread beat = Thread.ofVirtual().name(name + "-heartbeat").start(() -> beat(task));
        try {
            if (task.attempt() > 1) {
                // A previous attempt's test container may still be running (its worker died mid-test) with the same
                // workspace mounted read-write. Stop it before this attempt touches anything; if that can't be
                // confirmed, don't start (fail closed): the lease runs out and the task is retried later.
                try {
                    int stopped = sandbox.stopAll(task.id());
                    if (stopped > 0) {
                        log.warn("{} stopped {} sandbox container(s) left by an earlier attempt on {}", name, stopped,
                                task.id());
                    }
                } catch (IllegalStateException e) {
                    throw new RecoveryBlockedException(task.id(), e);
                }
            }
            AgentLoop.Outcome outcome = loop.run(task, name);
            log.info("{} finished with {}: {}", name, task.id(), outcome);
            return outcome;
        } finally {
            beat.interrupt(); // a crashed worker's heartbeat stops too: that is what lets the lease run out
        }
    }

    private void beat(Task task) {
        try {
            while (!Thread.currentThread().isInterrupted()) {
                Thread.sleep(heartbeat);
                try {
                    if (!tasks.heartbeat(task.id(), task.attempt(), lease)) {
                        return; // finished, paused or taken over: nothing left to renew
                    }
                } catch (RuntimeException e) {
                    // One failed renewal (a database blip) is not a lost lease: try again next beat. If renewals keep
                    // failing, the lease runs out, and every write this worker tries is refused by its fence.
                    log.warn("{} could not renew the lease on {}: {}", name, task.id(), e.getMessage());
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Runs {@link #runOnce} until the crash fault "kills" this worker, which then stays down for a while. */
    void poll(Duration idle, Duration downtime) {
        while (!Thread.currentThread().isInterrupted()) {
            try {
                if (runOnce().isEmpty()) {
                    Thread.sleep(idle);
                }
            } catch (SimulatedCrash crash) {
                log.warn("{} -- down for {}s, as if its process had died", crash.getMessage(), downtime.toSeconds());
                sleepQuietly(downtime);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (RuntimeException e) {
                log.error("{} poll failed", name, e);
                sleepQuietly(idle);
            }
        }
    }

    private static void sleepQuietly(Duration d) {
        try {
            Thread.sleep(d);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
