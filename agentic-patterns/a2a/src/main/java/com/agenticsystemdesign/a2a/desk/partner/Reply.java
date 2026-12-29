package com.agenticsystemdesign.a2a.desk.partner;

import org.a2aproject.sdk.spec.Task;

/** What came back from one call to a partner. The question behind every case: can the partner have started work? */
public sealed interface Reply {

    /** The partner's own record: the task has ended, or stopped to ask, or its stream ended early. */
    record Seen(Task task) implements Reply { }

    /** Nobody was there, so nothing was sent. */
    record NoConnection() implements Reply { }

    /** HTTP 401 or 403, and nothing else: a partner answers these before it acts on what we ask (Copperpan does). */
    record Refused(String why) implements Reply { }

    /** We can't subscribe to this task, or can't cancel it, because it is over. */
    record Finished() implements Reply { }

    /** An error, or an answer that is no task we can use. It says nothing about what was started, now or earlier. */
    record Failed(String why) implements Reply { }

    /**
     * No answer, or none that can be read. Asking again may help.
     *
     * @param last the task as last seen, or null when no task was seen on this call
     */
    record Lost(String why, Task last) implements Reply { }
}
