package com.agenticsystemdesign.personalassistant.task;

/** Where a task stands, as the router and the client see it. */
public enum TaskStatus {
    RUNNING,
    /** An action of the task waits on the user's card. */
    WAITING_APPROVAL,
    /** The agent asked the user something (needs_input), or the harness stopped a run at a limit. */
    WAITING_USER,
    /** The agent answered (done). A later message about it starts a new run. */
    DONE,
    /** Stopped for good (the user abandoned it, or a run failed past recovery). */
    STOPPED;

    public boolean open() {
        return this != DONE && this != STOPPED;
    }
}
