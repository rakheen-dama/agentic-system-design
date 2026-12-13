package com.agenticsystemdesign.agentsandharnesses.context;

import com.agenticsystemdesign.agentsandharnesses.contracts.ChatMessage;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolCall;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * The run record: every message the model was shown or sent, in {@code run_messages}.
 *
 * <p>Guarantee: <b>append-only, never rewritten</b>. The caller (the workflow, through its activities) chooses each
 * seq, and a write is insert-if-absent, so a retried activity writes the same (run, seq) again and changes nothing:
 * the first write wins and {@link #append} returns it. Compaction and artifacts change what the model is shown
 * ({@link ContextBuilder}), never this record.
 *
 * <p>Every entry can be stored, whoever wrote it: Postgres text and jsonb can't hold a NUL, so an {@link Entry} replaces
 * it ({@link #storable}) in its content and its tool calls, the moment it is made. A model reply with a NUL is
 * recorded (and paid for) once, never failed and bought again.
 */
@Component
public class RunRecord {

    private static final JsonMapper JSON = JsonMapper.shared();
    private static final TypeReference<List<ToolCall>> CALLS = new TypeReference<>() { };

    /** {@code harness} is the harness speaking to the model (wrap up, refused call, repeated call...). */
    public enum Role { USER, ASSISTANT, TOOL, HARNESS }

    /** One message of the record. {@code toolCalls} for ASSISTANT, {@code toolCallId} and maybe an artifact for TOOL. */
    public record Entry(int seq, Role role, String content, List<ToolCall> toolCalls, String toolCallId,
                        String artifactId) {

        public Entry {
            content = storable(content == null ? "" : content);
            toolCalls = toolCalls == null ? List.of() : toolCalls.stream()
                    .map(c -> new ToolCall(storable(c.id()), storable(c.name()), storable(c.argumentsJson())))
                    .toList();
            toolCallId = storable(toolCallId);
        }

        public static Entry task(String text) {
            return new Entry(0, Role.USER, text, List.of(), null, null);
        }

        public static Entry assistant(int seq, String text, List<ToolCall> calls) {
            return new Entry(seq, Role.ASSISTANT, text, calls, null, null);
        }

        public static Entry toolResult(int seq, String callId, String text, String artifactId) {
            return new Entry(seq, Role.TOOL, text, List.of(), callId, artifactId);
        }

        public static Entry harness(int seq, String text) {
            return new Entry(seq, Role.HARNESS, text, List.of(), null, null);
        }

        /** How the model is shown this entry. Harness notes reach it as user messages, marked as the harness's. */
        public ChatMessage toChatMessage() {
            return switch (role) {
                case USER -> ChatMessage.user(content);
                case HARNESS -> ChatMessage.user("Harness: " + content);
                case ASSISTANT -> ChatMessage.assistant(content, toolCalls);
                case TOOL -> ChatMessage.toolResult(toolCallId, content);
            };
        }
    }

    private final JdbcClient db;

    /** {@code text} as Postgres can store it: each NUL becomes U+FFFD (a binary file read, a model's stray byte). */
    public static String storable(String text) {
        return text == null ? null : text.replace('\0', '\uFFFD');
    }

    public RunRecord(JdbcClient db) {
        this.db = db;
    }

    /** Writes {@code entry} at its seq unless something is already there; returns what the record holds there. */
    public Entry append(String runId, Entry entry) {
        db.sql("""
                insert into run_messages (run_id, seq, role, content, tool_calls, tool_call_id, artifact_id)
                values (:runId, :seq, :role, :content, cast(:toolCalls as jsonb), :toolCallId, :artifactId)
                on conflict (run_id, seq) do nothing""")
                .param("runId", runId)
                .param("seq", entry.seq())
                .param("role", entry.role().name().toLowerCase(Locale.ROOT))
                .param("content", entry.content())
                .param("toolCalls", entry.role() == Role.ASSISTANT ? JSON.writeValueAsString(entry.toolCalls()) : null)
                .param("toolCallId", entry.toolCallId())
                .param("artifactId", entry.artifactId())
                .update();
        return at(runId, entry.seq()).orElseThrow();
    }

    public Optional<Entry> at(String runId, int seq) {
        return select("where run_id = ? and seq = ?", runId, seq).stream().findFirst();
    }

    /** The record as it stood before {@code seq}: what a model call at {@code seq} may see. */
    public List<Entry> before(String runId, int seq) {
        return select("where run_id = ? and seq < ? order by seq", runId, seq);
    }

    public List<Entry> all(String runId) {
        return before(runId, Integer.MAX_VALUE);
    }

    private List<Entry> select(String where, Object... params) {
        return db.sql("select seq, role, content, tool_calls::text as calls, tool_call_id, artifact_id "
                        + "from run_messages " + where)
                .params(params)
                .query((rs, row) -> new Entry(rs.getInt("seq"), Role.valueOf(rs.getString("role").toUpperCase(Locale.ROOT)),
                        rs.getString("content"),
                        rs.getString("calls") == null ? List.of() : JSON.readValue(rs.getString("calls"), CALLS),
                        rs.getString("tool_call_id"), rs.getString("artifact_id")))
                .list();
    }
}
