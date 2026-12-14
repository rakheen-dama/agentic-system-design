package com.agenticsystemdesign.supportagent.cases;

/**
 * Port (WP1): the in-process hub that wakes a case's open SSE streams. Two kinds of message, both ephemeral:
 * reply text as it is generated ({@link #delta}), and "something was committed" ({@link #committed}), after which a
 * stream reads the log from its cursor. Nothing here is the source of truth: a stream that missed a wake-up reads the
 * log on its next one, and a client that reconnects replays from {@code Last-Event-ID}.
 *
 * <p>Laptop stand-in: one instance, in-process. Production fans out across instances (Postgres LISTEN/NOTIFY, Redis
 * pub/sub); see engineering-with-spring-boot's real-time-updates.
 */
public interface LiveStream {

    /** A piece of the agent's reply in turn {@code turn}, as it is generated. */
    void delta(String caseId, int turn, String text);

    /** The text streamed so far in this turn is void (the gateway is retrying the call). */
    void deltaReset(String caseId, int turn);

    /** An event was committed: streams read the log after their cursor. */
    void committed(String caseId, long seq);

    /** Subscribes to a case; close the subscription when the stream ends. */
    Subscription subscribe(String caseId, Listener listener);

    interface Listener {
        void delta(int turn, String text);

        void deltaReset(int turn);

        void committed(long seq);
    }

    interface Subscription extends AutoCloseable {
        @Override
        void close();
    }
}
