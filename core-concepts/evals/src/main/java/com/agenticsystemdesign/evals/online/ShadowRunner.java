package com.agenticsystemdesign.evals.online;

import com.agenticsystemdesign.evals.EvalsProperties;
import com.agenticsystemdesign.evals.agent.AgentResult;
import com.agenticsystemdesign.evals.agent.SupportAgent;
import com.agenticsystemdesign.evals.agent.SupportRequest;
import com.agenticsystemdesign.evals.agent.SystemVersion;
import com.agenticsystemdesign.evals.shop.World;
import com.agenticsystemdesign.evals.shop.Worlds;
import jakarta.annotation.PreDestroy;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAdder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Runs a candidate version on a copy of a live conversation, after the live reply has been sent, and records what
 * it would have done.
 *
 * <p>Guarantees:
 * <ul>
 *   <li>It can't move money: the shadow world's payments are {@code DryRunPayments}, by type, and only record in
 *       {@code shadow_refunds}.</li>
 *   <li>It can't reach the customer: its reply goes into {@code shadow_runs} and nowhere else; nothing here holds
 *       a way to answer a request.</li>
 *   <li>It never delays or breaks the live reply: work is handed to one background thread through a bounded queue
 *       ({@code evals.online.shadow-queue}); when the queue is full the copy is dropped and counted, and a shadow
 *       failure is logged, never thrown to the caller.</li>
 *   <li>It sees what live saw: the conversation's snapshot of the customer's orders and the shop's date.</li>
 * </ul>
 * Laptop note: dropped copies are counted in memory (since the app started); production would export the counter
 * as a metric. On one laptop the shadow's model calls share the local model with live ones.
 */
@Component
public class ShadowRunner {

    private static final Logger log = LoggerFactory.getLogger(ShadowRunner.class);

    /** A copy of one live conversation for the shadow version. */
    record Task(Conversation live, SystemVersion shadow) { }

    private final SupportAgent agent;
    private final Worlds worlds;
    private final Conversations conversations;
    private final JsonMapper json;
    private final ThreadPoolExecutor executor;
    private final Map<String, LongAdder> dropped = new ConcurrentHashMap<>();

    public ShadowRunner(SupportAgent agent, Worlds worlds, Conversations conversations, JsonMapper json,
                        EvalsProperties props) {
        this.agent = agent;
        this.worlds = worlds;
        this.conversations = conversations;
        this.json = json;
        this.executor = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(props.online().shadowQueue()),
                Thread.ofPlatform().name("shadow-runner").daemon().factory(),
                (job, pool) -> countDrop(((Job) job).experimentId()));
    }

    /** Hands a copy to the shadow thread, or drops (and counts) it if the queue is full. Never blocks. */
    void submit(Conversation live, SystemVersion shadow) {
        executor.execute(new Job(new Task(live, shadow)));
    }

    private void countDrop(String experimentId) {
        dropped.computeIfAbsent(String.valueOf(experimentId), k -> new LongAdder()).increment();
    }

    /** Copies dropped because the queue was full, for one experiment, since the app started. */
    public long dropped(String experimentId) {
        LongAdder n = dropped.get(experimentId);
        return n == null ? 0 : n.sum();
    }

    void run(Task task) {
        Conversation live = task.live();
        SystemVersion version = task.shadow();
        World world = worlds.shadow(live.conversationId(), version.id(), live.snapshot().orders(),
                live.snapshot().asOf());
        // Its own gateway run: the shadow's spend and steps never count against the live conversation's caps.
        String runId = live.conversationId() + "/shadow/" + version.id();
        AgentResult result = agent.handle(SupportRequest.of(runId, live.customerId(), live.message()), world, version);
        Divergence divergence = Divergence.between(live.trace(), result.trace());
        conversations.saveShadow(live.conversationId(), version.id(), result,
                json.writeValueAsString(world.payments().ledger()), divergence);
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }

    private final class Job implements Runnable {

        private final Task task;

        Job(Task task) {
            this.task = task;
        }

        String experimentId() {
            return task.live().experimentId();
        }

        @Override
        public void run() {
            try {
                ShadowRunner.this.run(task);
            } catch (RuntimeException e) {
                log.warn("shadow run of {} for conversation {} failed", task.shadow().name(),
                        task.live().conversationId(), e);
            }
        }
    }
}
