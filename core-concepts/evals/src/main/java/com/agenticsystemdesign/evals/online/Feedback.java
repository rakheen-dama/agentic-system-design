package com.agenticsystemdesign.evals.online;

import java.util.NoSuchElementException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * What customers tell us: a thumbs up or down with an optional comment. Guarantee: feedback is stored against a
 * conversation (a foreign key), and the conversation names its version and arm, so a thumbs-down always counts
 * against the version that served it. The behavioural signal, a reopen, is never stored: {@link OnlineMetrics}
 * derives it from the conversations themselves, so it can't drift from them.
 */
@Component
public class Feedback {

    public enum Rating { UP, DOWN }

    private final JdbcClient jdbc;
    private final Conversations conversations;

    public Feedback(JdbcClient jdbc, Conversations conversations) {
        this.jdbc = jdbc;
        this.conversations = conversations;
    }

    /** @throws NoSuchElementException for a conversation that doesn't exist */
    public void record(String conversationId, Rating rating, String comment) {
        if (!conversations.exists(conversationId)) {
            throw new NoSuchElementException("no conversation " + conversationId);
        }
        jdbc.sql("insert into feedback (conversation_id, rating, comment) values (?, ?, ?)")
                .params(conversationId, rating.name(), comment == null || comment.isBlank() ? null : comment)
                .update();
    }
}
