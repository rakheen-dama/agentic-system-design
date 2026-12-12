package com.agenticsystemdesign.agentsandharnesses.worker;

/**
 * A worker took over a task but couldn't confirm the earlier attempt's test containers had stopped, so it didn't
 * start: they mount the same workspace. The task keeps this worker's lease until it runs out; then the reaper puts
 * it back in the queue and the next attempt tries the cleanup again.
 */
public class RecoveryBlockedException extends RuntimeException {

    public RecoveryBlockedException(String taskId, Throwable cause) {
        super("not resuming " + taskId + ": " + cause.getMessage(), cause);
    }
}
