package com.agenticsystemdesign.agentsandharnesses.tools;

import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * A flaky code host for the demo ({@code demo.sh flaky}) and the tests: the first N reads of a revision fail with a
 * transient error, so the tool activity throws and Temporal retries it. The history then shows attempt N + 1, and
 * the model sees one result. Off unless {@code agent.faults.code-host-failures} is set.
 */
@Component
public class CodeHostFaults {

    private final AtomicInteger remaining;

    CodeHostFaults(@Value("${agent.faults.code-host-failures:0}") int failures) {
        this.remaining = new AtomicInteger(failures);
    }

    /** The next {@code reads} code-host reads fail, whatever was configured. */
    public void failNext(int reads) {
        remaining.set(reads);
    }

    void beforeRead(String revision) {
        if (remaining.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
            throw new CodeHostUnavailableException("code host unavailable reading " + revision
                    + " (injected by agent.faults.code-host-failures)");
        }
    }

    /** Transient: the same call may succeed in a moment, so the activity throws and Temporal retries it. */
    public static final class CodeHostUnavailableException extends RuntimeException {

        CodeHostUnavailableException(String message) {
            super(message);
        }
    }
}
