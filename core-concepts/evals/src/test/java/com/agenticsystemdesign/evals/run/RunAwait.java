package com.agenticsystemdesign.evals.run;

import static org.awaitility.Awaitility.await;

import java.time.Duration;

/** Waits for a background eval run to reach COMPLETE or INCOMPLETE. */
public final class RunAwait {

    private RunAwait() {
    }

    public static EvalRun finished(Runs runs, String runId) {
        await().dontCatchUncaughtExceptions().atMost(Duration.ofSeconds(60)).pollInterval(Duration.ofMillis(50))
                .until(() -> runs.load(runId).orElseThrow().finished());
        return runs.load(runId).orElseThrow();
    }
}
