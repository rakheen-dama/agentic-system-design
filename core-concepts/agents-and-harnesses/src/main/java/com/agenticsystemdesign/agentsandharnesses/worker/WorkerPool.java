package com.agenticsystemdesign.agentsandharnesses.worker;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.agent.AgentLoop;
import com.agenticsystemdesign.agentsandharnesses.gateway.RunScope;
import com.agenticsystemdesign.agentsandharnesses.sandbox.Sandbox;
import com.agenticsystemdesign.agentsandharnesses.task.TaskStore;
import com.agenticsystemdesign.agentsandharnesses.trace.Trace;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * The workers (worker-a, worker-b, ...) polling the queue, each on its own virtual thread, and the lease reaper.
 * Off in the smoke tests ({@code agent.workers.enabled=false}): they drive one worker step by step instead.
 */
@Component
public class WorkerPool {

    private static final Logger log = LoggerFactory.getLogger("harness");

    private final AgentProperties.Workers config;
    private final TaskStore tasks;
    private final Trace trace;
    private final List<Worker> workers = new ArrayList<>();
    private final List<Thread> threads = new ArrayList<>();

    public WorkerPool(AgentProperties props, AgentLoop loop, TaskStore tasks, Trace trace, Sandbox sandbox) {
        this.config = props.workers();
        this.tasks = tasks;
        this.trace = trace;
        for (int i = 0; i < config.count(); i++) {
            workers.add(new Worker("worker-" + (char) ('a' + i), loop, tasks, sandbox, config));
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        if (!config.enabled()) {
            return;
        }
        // Down for longer than a lease, so the demo shows the other worker taking over.
        var downtime = config.lease().plus(config.reaperInterval()).multipliedBy(2);
        for (Worker w : workers) {
            threads.add(Thread.ofVirtual().name(w.name()).start(() -> w.poll(config.poll(), downtime)));
        }
        log.info("started {} workers", workers.size());
    }

    public Worker worker(String name) {
        return workers.stream().filter(w -> w.name().equals(name)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("no worker " + name));
    }

    /**
     * The reaper: a RUNNING task whose lease has expired belongs to a dead worker, so it goes back in the queue.
     * Tasks waiting for approval hold no lease and stay paused, through a restart too.
     */
    @Scheduled(fixedDelayString = "${agent.workers.reaper-interval}")
    public void reap() {
        if (config.enabled()) {
            reapNow();
        }
    }

    public List<String> reapNow() {
        List<String> requeued = tasks.requeueExpired();
        for (String id : requeued) {
            log.warn("reaper: lease on {} expired, back in the queue", id);
            trace.event(new RunScope(id, 0, "reaper", "harness"), "lease-expired", "requeued for another worker");
        }
        return requeued;
    }
}
