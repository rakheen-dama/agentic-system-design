package com.agenticsystemdesign.personalassistant.memory;

import com.agenticsystemdesign.personalassistant.gateway.BudgetExceededException;
import com.agenticsystemdesign.personalassistant.gateway.ContextOverflowException;
import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.failure.ActivityFailure;
import io.temporal.workflow.CompletablePromise;
import io.temporal.workflow.Workflow;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import org.slf4j.Logger;

/**
 * The single writer of one user's memory ({@code memory-<user>}, on the user's cell queue). Guarantee: <b>memory jobs
 * and forgets run one at a time, in the order they arrived</b>, so a job can't read the profile before a forget and
 * write the fact back after it. Signals and updates only queue work; the main loop runs it. A forget's update returns
 * once its turn has run. A job that fails past its retries is logged and skipped (memory is best effort; its task's
 * answer stands); a forget that fails fails its update, so the user sees it.
 *
 * <p>After {@link #CONTINUE_AS_NEW_AFTER} items, with nothing queued and no update waiting, it continues as new: its
 * history stays bounded, and nothing needs carrying (each job's "done" lives in {@code memory_jobs}).
 */
public class MemoryWorkflowImpl implements MemoryWorkflow {

    static final int CONTINUE_AS_NEW_AFTER = 200;

    private static final Logger log = Workflow.getLogger(MemoryWorkflowImpl.class);
    private static final String[] NOT_RETRYABLE = {IllegalArgumentException.class.getName(),
            BudgetExceededException.class.getName(), ContextOverflowException.class.getName()};

    /** A task run to review, or (with {@code forget}) a forget whose update waits on {@code result}. */
    private record Item(String taskId, int run, String forget, CompletablePromise<ForgetResult> result) { }

    /** A job makes one model call (the gateway retries the provider itself): a second attempt is for a lost worker. */
    private final MemoryActivities jobs = Workflow.newActivityStub(MemoryActivities.class,
            options(Duration.ofMinutes(10), 2));
    private final MemoryActivities forgets = Workflow.newActivityStub(MemoryActivities.class,
            options(Duration.ofMinutes(1), 5));
    private final Deque<Item> queue = new ArrayDeque<>();
    private int handled;

    @Override
    public void run() {
        while (true) {
            Workflow.await(() -> !queue.isEmpty() || handled >= CONTINUE_AS_NEW_AFTER);
            if (!queue.isEmpty()) {
                handle(queue.poll());
                continue;
            }
            Workflow.await(() -> !queue.isEmpty() || Workflow.isEveryHandlerFinished());
            if (queue.isEmpty()) {
                Workflow.continueAsNew();
            }
        }
    }

    @Override
    public void taskFinished(String taskId, int run) {
        queue.add(new Item(taskId, run, null, null));
    }

    @Override
    public ForgetResult forget(String what) {
        CompletablePromise<ForgetResult> result = Workflow.newPromise();
        queue.add(new Item(null, 0, what, result));
        return result.get();
    }

    private void handle(Item item) {
        handled++;
        if (item.forget() != null) {
            try {
                item.result().complete(forgets.forget(item.forget()));
            } catch (ActivityFailure e) {
                item.result().completeExceptionally(e);
            }
            return;
        }
        try {
            var result = jobs.review(item.taskId(), item.run());
            log.info("memory job task={} run={} applied={} refused={}", item.taskId(), item.run(),
                    result.applied().size(), result.refused().size());
        } catch (ActivityFailure e) {
            log.warn("memory job task={} run={} failed: {}", item.taskId(), item.run(), String.valueOf(e.getCause()));
        }
    }

    private static ActivityOptions options(Duration timeout, int attempts) {
        return ActivityOptions.newBuilder()
                .setStartToCloseTimeout(timeout)
                .setRetryOptions(RetryOptions.newBuilder()
                        .setInitialInterval(Duration.ofSeconds(1))
                        .setBackoffCoefficient(2)
                        .setMaximumInterval(Duration.ofSeconds(20))
                        .setMaximumAttempts(attempts)
                        .setDoNotRetry(NOT_RETRYABLE)
                        .build())
                .build();
    }
}
