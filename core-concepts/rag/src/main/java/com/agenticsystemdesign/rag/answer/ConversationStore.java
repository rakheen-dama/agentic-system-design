package com.agenticsystemdesign.rag.answer;

import com.agenticsystemdesign.rag.retrieve.Turn;
import java.util.List;
import java.util.Locale;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * Conversation history, kept by the server. The client sends only a conversation id, never the turns: history a
 * client could write would let it put words in the assistant's mouth, and those words steer the follow-up rewrite.
 * A conversation belongs to the user who started it; anyone else gets "not found", never the history (and never a
 * hint that it exists).
 */
@Repository
public class ConversationStore {

    /** The rewrite needs the last few turns, not the whole conversation. */
    static final int HISTORY_TURNS = 10;

    private final JdbcClient jdbc;

    public ConversationStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Conversation ids are the server's: a new one is random, so nobody can guess or pre-claim one. */
    public String newConversationId() {
        return "conv-" + UUID.randomUUID();
    }

    /** @throws NoSuchElementException for an unknown conversation, or one that belongs to someone else */
    public List<Turn> history(String conversationId, String userId) {
        requireOwner(conversationId, userId);
        List<Turn> newestFirst = jdbc.sql("""
                        SELECT role, text FROM conversation_turns WHERE conversation_id = ?
                        ORDER BY seq DESC LIMIT ?""")
                .params(conversationId, HISTORY_TURNS)
                .query((rs, n) -> new Turn(Turn.Role.valueOf(rs.getString("role").toUpperCase(Locale.ROOT)),
                        rs.getString("text")))
                .list();
        return newestFirst.reversed();
    }

    /**
     * Stores one question and its answer as the next two turns. A transaction-scoped lock on the conversation
     * keeps two answers finishing at once from taking the same sequence numbers.
     */
    @Transactional
    public void append(String conversationId, String userId, String question, String answer) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtext(?))").param(conversationId).query((rs, n) -> 1).single();
        Optional<String> owner = owner(conversationId);
        if (owner.isPresent() && !owner.get().equals(userId)) {
            throw notFound(conversationId);
        }
        insert(conversationId, userId, "user", question);
        insert(conversationId, userId, "assistant", answer);
    }

    private void insert(String conversationId, String userId, String role, String text) {
        jdbc.sql("""
                        INSERT INTO conversation_turns (conversation_id, seq, user_id, role, text)
                        SELECT ?, coalesce(max(seq), 0) + 1, ?, ?, ? FROM conversation_turns WHERE conversation_id = ?""")
                .params(conversationId, userId, role, text, conversationId).update();
    }

    private void requireOwner(String conversationId, String userId) {
        if (!owner(conversationId).map(userId::equals).orElse(false)) {
            throw notFound(conversationId);
        }
    }

    private Optional<String> owner(String conversationId) {
        return jdbc.sql("SELECT user_id FROM conversation_turns WHERE conversation_id = ? ORDER BY seq LIMIT 1")
                .param(conversationId).query(String.class).optional();
    }

    private static NoSuchElementException notFound(String conversationId) {
        return new NoSuchElementException("no conversation " + conversationId);
    }
}
