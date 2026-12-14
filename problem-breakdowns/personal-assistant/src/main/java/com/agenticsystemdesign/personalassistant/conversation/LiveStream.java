package com.agenticsystemdesign.personalassistant.conversation;

/**
 * Port (WP0): the in-process hub that wakes a user's open SSE streams. Two kinds of message, both ephemeral: reply
 * text as it is generated ({@link #delta}), and "something was committed" ({@link #committed}), after which a stream
 * reads the log from its cursor. Nothing here is the source of truth: a stream that missed a wake-up reads the log on
 * its next one, and a client that reconnects replays from {@code Last-Event-ID}.
 *
 * <p>Laptop stand-in: one instance, in-process. Production fans out across instances (Postgres LISTEN/NOTIFY, Redis
 * pub/sub); see engineering-with-spring-boot's real-time-updates.
 */
public interface LiveStream {

    /** A piece of a task's reply, as it is generated. */
    void delta(String userId, String taskId, String text);

    /** The text streamed so far for this task's current reply is void (the gateway is retrying the call). */
    void deltaReset(String userId, String taskId);

    /** An event was committed: streams read the log after their cursor. */
    void committed(String userId, long seq);

    /** Subscribes to a user's conversation; close the subscription when the stream ends. */
    Subscription subscribe(String userId, Listener listener);

    interface Listener {
        void delta(String taskId, String text);

        void deltaReset(String taskId);

        void committed(long seq);
    }

    interface Subscription extends AutoCloseable {
        @Override
        void close();
    }
}
