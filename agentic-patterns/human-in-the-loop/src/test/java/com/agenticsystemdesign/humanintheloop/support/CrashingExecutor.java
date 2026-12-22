package com.agenticsystemdesign.humanintheloop.support;

import com.agenticsystemdesign.humanintheloop.box.Executor;
import com.agenticsystemdesign.humanintheloop.desk.DeskSteps;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.context.annotation.Primary;

/** The real executor, with one accident a test can order. Imported, never scanned. */
@Primary
public class CrashingExecutor implements DeskSteps.Execute {

    public enum Accident {
        NONE,
        /** It commits, and the answer is lost on the way back. */
        ANSWER_LOST,
        /** It hangs until its worker is killed: before it did anything, or after the commit. */
        DIES_BEFORE, DIES_AFTER
    }

    private final Executor real;
    private final AtomicReference<Accident> next = new AtomicReference<>(Accident.NONE);
    private final AtomicReference<Runnable> first = new AtomicReference<>();
    private volatile CountDownLatch hanging = new CountDownLatch(1);

    public CrashingExecutor(Executor real) {
        this.real = real;
    }

    public void order(Accident accident) {
        hanging = new CountDownLatch(1);
        next.set(accident);
    }

    /** Something that happens between the next decision and its execution. */
    public void beforeNext(Runnable event) {
        first.set(event);
    }

    public CountDownLatch hanging() {
        return hanging;
    }

    @Override
    public DeskSteps.Execution execute(String proposalId, int version) {
        Runnable event = first.getAndSet(null);
        if (event != null) {
            event.run();
        }
        Accident accident = next.getAndSet(Accident.NONE);
        if (accident == Accident.DIES_BEFORE) {
            hang();
        }
        DeskSteps.Execution execution = real.execute(proposalId, version);
        if (accident == Accident.DIES_AFTER) {
            hang();
        }
        if (accident == Accident.ANSWER_LOST) {
            throw new IllegalStateException("the answer was lost after the commit (injected)");
        }
        return execution;
    }

    private void hang() {
        hanging.countDown();
        try {
            Thread.sleep(Duration.ofMinutes(5));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        throw new AssertionError("the worker died here");
    }
}
