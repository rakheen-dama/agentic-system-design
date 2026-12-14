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
    /** Stopped for good. Not written today: a failed run waits for the user (WAITING_USER) instead. */
    STOPPED;

    /**
     * What a plain reply (no tool call) leaves the task in: a reply that ends with a question waits for the user
     * (needs_input), any other is the answer (done). The lesson's model returns the status itself; a 4B rarely calls
     * {@code ask_user} and asks in plain text instead (seen live), so the harness reads the reply's last character.
     */
    public static TaskStatus afterReply(String reply) {
        String text = reply == null ? "" : reply.strip();
        return text.endsWith("?") ? WAITING_USER : DONE;
    }

    public boolean open() {
        return this != DONE && this != STOPPED;
    }
}
