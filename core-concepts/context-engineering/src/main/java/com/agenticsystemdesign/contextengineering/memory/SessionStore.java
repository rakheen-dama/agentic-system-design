package com.agenticsystemdesign.contextengineering.memory;

import com.agenticsystemdesign.contextengineering.agent.SessionOptions;
import com.agenticsystemdesign.contextengineering.gateway.Message;
import com.agenticsystemdesign.contextengineering.gateway.ToolCall;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Support sessions and their transcripts, in Postgres. The transcript is append-only: compaction never deletes a
 * turn, it moves the session's {@code context_start_seq} forward and stores a summary, and masking marks a turn
 * instead of rewriting it. So the full record is always there for an audit or a lookup, and the active context
 * is a view over it.
 */
public class SessionStore {

    public record Session(String id, String customerId, SessionOptions options, List<String> loadedTools,
                          int contextStartSeq, String summaryKind, String summaryText, String summarySignature,
                          boolean ended) { }

    public record Turn(int seq, Message message, String maskedEvidenceId) { }

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public SessionStore(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public void create(String id, String customerId, SessionOptions options) {
        jdbc.sql("insert into support_session (id, customer_id, options) values (?, ?, ?::jsonb)")
                .params(id, customerId, json.writeValueAsString(options)).update();
    }

    public Session get(String id) {
        return jdbc.sql("select * from support_session where id = ?").param(id).query(this::session).optional()
                .orElseThrow(() -> new NoSuchElementException("No session " + id));
    }

    /** Earlier sessions of a customer, oldest first (the archive FULL_HISTORY replays). */
    public List<Session> earlierSessions(String customerId, String beforeSessionId) {
        return jdbc.sql("""
                select * from support_session
                where customer_id = ? and id <> ? and ended_at is not null order by created_at""")
                .params(customerId, beforeSessionId).query(this::session).list();
    }

    @Transactional
    public int append(String sessionId, Message m) {
        // Appends to one session run one at a time (the row lock); different sessions don't wait for each other.
        jdbc.sql("select id from support_session where id = ? for update").param(sessionId).query(String.class)
                .optional().orElseThrow(() -> new NoSuchElementException("No session " + sessionId));
        int seq = jdbc.sql("select coalesce(max(seq), 0) + 1 from conversation_turn where session_id = ?")
                .param(sessionId).query(Integer.class).single();
        jdbc.sql("""
                insert into conversation_turn (session_id, seq, role, section, content, tool_calls, tool_call_id, tool_name)
                values (?, ?, ?, ?, ?, ?::jsonb, ?, ?)""")
                .params(sessionId, seq, m.role().name(), m.section(), m.content(),
                        m.hasToolCalls() ? json.writeValueAsString(m.toolCalls().stream().map(c -> Map.of(
                                "id", c.id(), "name", c.name(), "raw", String.valueOf(c.rawArguments()))).toList())
                                : null,
                        m.toolCallId(), m.toolName())
                .update();
        return seq;
    }

    /** Every turn from {@code fromSeq} on, in order. */
    public List<Turn> turns(String sessionId, int fromSeq) {
        return jdbc.sql("select * from conversation_turn where session_id = ? and seq >= ? order by seq")
                .params(sessionId, fromSeq).query(this::turn).list();
    }

    public void mask(String sessionId, int seq, String evidenceId) {
        jdbc.sql("update conversation_turn set masked_evidence_id = ? where session_id = ? and seq = ?")
                .params(evidenceId, sessionId, seq).update();
    }

    public void summarize(String sessionId, String kind, String text, String signature, int contextStartSeq) {
        jdbc.sql("""
                update support_session set summary_kind = ?, summary_text = ?, summary_signature = ?, context_start_seq = ?
                where id = ?""").params(kind, text, signature, contextStartSeq, sessionId).update();
    }

    public void setLoadedTools(String sessionId, List<String> names) {
        jdbc.sql("update support_session set loaded_tools = ?::jsonb where id = ?")
                .params(json.writeValueAsString(names), sessionId).update();
    }

    public void end(String sessionId) {
        jdbc.sql("update support_session set ended_at = now() where id = ? and ended_at is null").param(sessionId)
                .update();
    }

    private Session session(ResultSet rs, int row) throws SQLException {
        return new Session(rs.getString("id"), rs.getString("customer_id"),
                json.readValue(rs.getString("options"), SessionOptions.class),
                json.readValue(rs.getString("loaded_tools"), new TypeReference<List<String>>() { }),
                rs.getInt("context_start_seq"), rs.getString("summary_kind"), rs.getString("summary_text"),
                rs.getString("summary_signature"), rs.getTimestamp("ended_at") != null);
    }

    private Turn turn(ResultSet rs, int row) throws SQLException {
        List<ToolCall> calls = new ArrayList<>();
        String raw = rs.getString("tool_calls");
        if (raw != null) {
            for (JsonNode c : json.readTree(raw)) {
                String args = c.path("raw").asString();
                JsonNode parsed = parse(args);
                calls.add(new ToolCall(c.path("id").asString(), c.path("name").asString(), parsed, args));
            }
        }
        Message m = new Message(Message.Role.valueOf(rs.getString("role")), rs.getString("content"), calls,
                rs.getString("tool_call_id"), rs.getString("tool_name"), null, rs.getString("section"));
        return new Turn(rs.getInt("seq"), m, rs.getString("masked_evidence_id"));
    }

    private JsonNode parse(String args) {
        try {
            JsonNode node = json.readTree(args);
            return node.isObject() ? node : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    public Optional<Session> find(String id) {
        return jdbc.sql("select * from support_session where id = ?").param(id).query(this::session).optional();
    }
}
