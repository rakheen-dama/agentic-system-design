package com.agenticsystemdesign.contextengineering.budget;

/** The run has made every model call it is allowed (retries included), so the next one was never sent. */
public class StepLimitExceededException extends RuntimeException {

    public StepLimitExceededException(String runId, int maxSteps) {
        super("Run %s reached its limit of %d model calls".formatted(runId, maxSteps));
    }
}
