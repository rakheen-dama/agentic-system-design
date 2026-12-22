package com.agenticsystemdesign.a2a.desk.partner;

import org.a2aproject.sdk.spec.Task;

/** How an order ended, as far as the hall can know. There is no case for "probably not". */
public sealed interface Outcome {

    /**
     * The partner's own record, in a terminal state. After a send, this is the only source of "not arranged".
     *
     * @param why why we stopped waiting, or empty when the task ended by itself
     */
    record Settled(Task task, String why) implements Outcome { }

    /** Nothing can have started: no send got through, or every one was refused before it was read. */
    record NotStarted(String why) implements Outcome { }

    /** It may have happened. {@code taskId} is null when the partner never told us one. */
    record Unknown(String taskId, String why) implements Outcome { }
}
