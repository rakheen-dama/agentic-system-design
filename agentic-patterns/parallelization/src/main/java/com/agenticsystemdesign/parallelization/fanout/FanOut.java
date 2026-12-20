package com.agenticsystemdesign.parallelization.fanout;

import com.agenticsystemdesign.parallelization.fanout.BranchResult.Done;
import com.agenticsystemdesign.parallelization.fanout.BranchResult.Failed;
import com.agenticsystemdesign.parallelization.fanout.BranchResult.Failure;
import com.agenticsystemdesign.parallelization.fanout.BranchResult.TimedOut;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;

/**
 * Runs branches side by side and gives back one result for each, in the order they were planned.
 *
 * <p>Two things hold however the branches end. At most {@code slots} of them work at the same time. And when
 * {@link #run} returns, nothing it started is still running, because closing an executor waits for its threads. That
 * needs branches that stop when interrupted; one that doesn't holds {@code run} open past its deadline.
 *
 * <p>{@code StructuredTaskScope} is the same idea as a JDK API, but still a preview in Java 25.
 */
public final class FanOut {

    private final Function<Throwable, Failure> classify;

    /** @param classify says what an exception thrown by a branch means for whoever reads the results */
    public FanOut(Function<Throwable, Failure> classify) {
        this.classify = classify;
    }

    /** @throws CancellationException if the calling thread is interrupted; every branch has stopped by then */
    public <T> List<BranchResult<T>> run(List<Branch<T>> branches, Limits limits) {
        long groupEnd = System.nanoTime() + limits.group().toNanos();
        Semaphore slots = new Semaphore(limits.slots());
        try (ExecutorService supervisors = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<BranchResult<T>>> supervised = new ArrayList<>();
            for (Branch<T> branch : branches) {
                supervised.add(supervisors.submit(() -> supervise(branch, slots, limits.branch(), groupEnd)));
            }
            try {
                List<BranchResult<T>> results = new ArrayList<>();
                for (Future<BranchResult<T>> result : supervised) {
                    results.add(result.get());
                }
                return results;
            } catch (InterruptedException e) {
                supervisors.shutdownNow(); // interrupts the supervisors, and each of them cancels its call
                Thread.currentThread().interrupt();
                throw new CancellationException("interrupted while waiting for the branches");
            } catch (ExecutionException e) {
                throw new IllegalStateException("a supervisor failed", e.getCause());
            }
        }
    }

    private <T> BranchResult<T> supervise(Branch<T> branch, Semaphore slots, Duration branchLimit, long groupEnd)
            throws InterruptedException {
        long queued = System.nanoTime();
        if (!slots.tryAcquire(groupEnd - queued, TimeUnit.NANOSECONDS)) {
            return new TimedOut<>(branch.id(), false, since(queued));
        }
        try {
            // Look at the clock again: when the group's deadline ends a hung branch, its slot comes free at that very
            // moment, and this branch may be the one that got it.
            long started = System.nanoTime();
            long groupLeft = groupEnd - started;
            if (groupLeft <= 0) {
                return new TimedOut<>(branch.id(), false, since(queued));
            }
            return call(branch, started, Math.min(branchLimit.toNanos(), groupLeft));
        } finally {
            slots.release(); // after call() has closed its executor, so after the call has really ended
        }
    }

    private <T> BranchResult<T> call(Branch<T> branch, long started, long nanosAllowed) throws InterruptedException {
        try (ExecutorService own = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<T> call = own.submit(branch.work());
            try {
                return new Done<>(branch.id(), call.get(nanosAllowed, TimeUnit.NANOSECONDS), since(started));
            } catch (TimeoutException e) {
                return new TimedOut<>(branch.id(), true, since(started));
            } catch (ExecutionException e) {
                return new Failed<>(branch.id(), classify.apply(e.getCause()), since(started));
            } finally {
                call.cancel(true); // interrupts the call; does nothing if it has finished
            }
        }
    }

    private static Duration since(long nanoTime) {
        return Duration.ofNanos(System.nanoTime() - nanoTime);
    }
}
