package com.agenticsystemdesign.agentsandharnesses.task;

/**
 * Where a task is. QUEUED and RUNNING are worker states; WAITING_APPROVAL holds no worker at all; the last three
 * are final.
 */
public enum TaskStatus {
    QUEUED, RUNNING, WAITING_APPROVAL, DONE, INCOMPLETE, FAILED;

    public boolean isFinal() {
        return this == DONE || this == INCOMPLETE || this == FAILED;
    }
}
