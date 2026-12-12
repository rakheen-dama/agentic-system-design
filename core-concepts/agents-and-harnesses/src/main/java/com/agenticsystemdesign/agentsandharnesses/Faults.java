package com.agenticsystemdesign.agentsandharnesses;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

/**
 * Fault injection for the demo and the smoke tests: a slow or flaky code host, a worker that dies after a given
 * step, a sandbox that can't start. Set through {@code POST /admin/faults}; everything is off by default.
 */
@Component
public class Faults {

    private volatile long codeHostLatencyMs;
    private final AtomicInteger codeHostFailures = new AtomicInteger();
    private final Map<String, Integer> crashAfterStep = new ConcurrentHashMap<>();
    private volatile boolean sandboxDown;
    private volatile long writePauseMs;
    private volatile boolean insideWrite;

    public record Settings(Long codeHostLatencyMs, Integer codeHostFailures, String crashWorker,
                           Integer crashAfterStep, Boolean sandboxDown) { }

    public void apply(Settings s) {
        if (s.codeHostLatencyMs() != null) {
            codeHostLatencyMs = s.codeHostLatencyMs();
        }
        if (s.codeHostFailures() != null) {
            codeHostFailures.set(s.codeHostFailures());
        }
        if (s.crashWorker() != null && s.crashAfterStep() != null) {
            crashAfterStep.put(s.crashWorker(), s.crashAfterStep());
        }
        if (s.sandboxDown() != null) {
            sandboxDown = s.sandboxDown();
        }
    }

    /** Tests only: hold every write tool this long, inside its lock, to attack the window between check and write. */
    public void pauseWrites(long ms) {
        writePauseMs = ms;
    }

    public void pauseInsideWrite() {
        if (writePauseMs <= 0) {
            return;
        }
        insideWrite = true;
        try {
            Thread.sleep(writePauseMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            insideWrite = false;
        }
    }

    public boolean insideWrite() {
        return insideWrite;
    }

    public void reset() {
        writePauseMs = 0;
        codeHostLatencyMs = 0;
        codeHostFailures.set(0);
        crashAfterStep.clear();
        sandboxDown = false;
    }

    public long codeHostLatencyMs() {
        return codeHostLatencyMs;
    }

    /** True (and one fewer left) when the next code host call should fail. */
    public boolean takeCodeHostFailure() {
        return codeHostFailures.getAndUpdate(n -> Math.max(0, n - 1)) > 0;
    }

    /**
     * True once, when this worker has just completed the step it is meant to die after. {@code crashWorker: any}
     * means whichever worker gets there first (the demo can't choose which worker claims a task).
     */
    public boolean shouldCrash(String worker, int turnsDone) {
        for (String key : new String[] {worker, "any"}) {
            Integer step = crashAfterStep.get(key);
            if (step != null && turnsDone >= step && crashAfterStep.remove(key, step)) {
                return true;
            }
        }
        return false;
    }

    public boolean sandboxDown() {
        return sandboxDown;
    }
}
