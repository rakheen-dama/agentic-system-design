package com.agenticsystemdesign.personalassistant.task;

import com.agenticsystemdesign.personalassistant.cell.Cell;
import com.agenticsystemdesign.personalassistant.gateway.Message;
import com.agenticsystemdesign.personalassistant.gateway.ToolCall;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;

/**
 * One user's tasks and each task's history, in the user's database ({@link TaskStores#of}). The history is the loop's
 * checkpoint: the model reply and its tool calls are saved before any tool runs, each result after it ran, so a
 * resumed task rebuilds exactly what the model has seen. Every append is idempotent by its dedupe key. Tool calls are
 * stored as their raw arguments (what the model wrote).
 */
public class TaskStore {

    private final Cell cell;
    private final JsonMapper json;

    TaskStore(Cell cell, JsonMapper json) {
        this.cell = cell;
        this.json = json;
    }

    /** Creates the task (RUNNING), or returns it if it exists. */
    public Task create(String taskId, String goal) {
        cell.jdbc().sql("insert into tasks (task_id, goal, status) values (:id, :g, 'RUNNING') on conflict do nothing")
                .param("id", taskId).param("g", goal).update();
        return find(taskId).orElseThrow();
    }

    public Optional<Task> find(String taskId) {
        return cell.jdbc().sql("select * from tasks where task_id = :id").param("id", taskId)
                .query(Task.class).optional();
    }

    /** The user's tasks, most recently updated first. */
    public List<Task> recent(int limit) {
        return cell.jdbc().sql("select * from tasks order by updated_at desc limit :n").param("n", limit)
                .query(Task.class).list();
    }

    public void update(String taskId, TaskStatus status, String summary) {
        cell.jdbc().sql("""
                        update tasks set status = :s, summary = coalesce(:sum, summary), updated_at = now()
                        where task_id = :id""")
                .param("id", taskId).param("s", status.name()).param("sum", summary).update();
    }

    /** Starts the task's next run: RUNNING, runs + 1; returns the run number. Idempotent per {@code runKey}. */
    public int startRun(String taskId, String runKey) {
        return cell.tx().execute(status -> {
            var started = cell.jdbc().sql("select run from task_messages where task_id = :id and dedupe_key = :k")
                    .param("id", taskId).param("k", "run:" + runKey).query(Integer.class).optional();
            if (started.isPresent()) {
                return started.get();
            }
            int run = cell.jdbc().sql("""
                            update tasks set runs = runs + 1, status = 'RUNNING', updated_at = now()
                            where task_id = :id returning runs""")
                    .param("id", taskId).query(Integer.class).single();
            // A marker row, so the same run key never starts a second run (it is not sent to the model).
            insert(taskId, run, "USER", "", "[]", null, "run-marker", "run:" + runKey, null);
            return run;
        });
    }

    /** Appends one message to the task's history; returns its seq (the first seq for a dedupe key already used). */
    public int append(String taskId, int run, Message m, String dedupeKey) {
        return cell.tx().execute(status -> {
            var existing = cell.jdbc().sql("select seq from task_messages where task_id = :id and dedupe_key = :k")
                    .param("id", taskId).param("k", dedupeKey).query(Integer.class).optional();
            if (existing.isPresent()) {
                return existing.get();
            }
            return insert(taskId, run, m.role().name(), m.content(), toolCalls(m.toolCalls()), m.toolCallId(),
                    m.toolName(), dedupeKey, m.replay() == null ? null : m.replay().text());
        });
    }

    public List<StoredMessage> history(String taskId) {
        return cell.jdbc().sql("""
                        select * from task_messages where task_id = :id and coalesce(tool_name, '') <> 'run-marker'
                        order by seq""")
                .param("id", taskId).query(this::message).list();
    }

    /** The message saved under {@code dedupeKey}, if any: a retried step or tool returns it instead of running. */
    Optional<Message> saved(String taskId, String dedupeKey) {
        return cell.jdbc().sql("select * from task_messages where task_id = :id and dedupe_key = :k")
                .param("id", taskId).param("k", dedupeKey).query(this::message).optional()
                .map(StoredMessage::message);
    }

    /** The conversation seqs of the user messages the task already has (a redelivery is ignored). */
    List<Long> takenSeqs(String taskId) {
        return cell.jdbc().sql("""
                        select cast(substring(dedupe_key from 5) as bigint) from task_messages
                        where task_id = :id and dedupe_key like 'msg:%'""")
                .param("id", taskId).query(Long.class).list();
    }

    /** Saves a big tool output (a whole page) and returns its reference. */
    public String saveArtifact(String taskId, String url, String content) {
        String ref = "page-" + UUID.randomUUID().toString().substring(0, 8);
        cell.jdbc().sql("insert into artifacts (ref, task_id, url, content) values (:r, :t, :u, :c)")
                .param("r", ref).param("t", taskId).param("u", url).param("c", content).update();
        return ref;
    }

    /** @return the artifact's content from {@code offset}, at most {@code length} characters, or empty */
    public Optional<String> readArtifact(String ref, int offset, int length) {
        return cell.jdbc().sql("select content from artifacts where ref = :r").param("r", ref)
                .query(String.class).optional()
                .map(c -> offset >= c.length() ? "" : c.substring(Math.max(0, offset),
                        Math.min(c.length(), Math.max(0, offset) + length)));
    }

    /** What the model wrote as a call's arguments. */
    static String raw(ToolCall c) {
        return c.rawArguments() != null ? c.rawArguments() : c.arguments() == null ? "" : c.arguments().toString();
    }

    private int insert(String taskId, int run, String role, String content, String toolCalls, String toolCallId,
                       String toolName, String dedupeKey, String replay) {
        int seq = cell.jdbc().sql("select coalesce(max(seq), 0) + 1 from task_messages where task_id = :id")
                .param("id", taskId).query(Integer.class).single();
        cell.jdbc().sql("""
                        insert into task_messages (task_id, seq, run, role, content, tool_calls, tool_call_id,
                                                   tool_name, dedupe_key, replay)
                        values (:id, :seq, :run, :role, :content, cast(:calls as jsonb), :callId, :tool, :key, :replay)""")
                .param("id", taskId).param("seq", seq).param("run", run).param("role", role)
                .param("content", content).param("calls", toolCalls).param("callId", toolCallId)
                .param("tool", toolName).param("key", dedupeKey).param("replay", replay).update();
        return seq;
    }

    private String toolCalls(List<ToolCall> calls) {
        ArrayNode array = json.createArrayNode();
        calls.forEach(c -> array.addObject().put("id", c.id()).put("name", c.name()).put("arguments", raw(c)));
        return array.toString();
    }

    private StoredMessage message(ResultSet rs, int n) throws SQLException {
        List<ToolCall> calls = new ArrayList<>();
        for (JsonNode c : json.readTree(rs.getString("tool_calls"))) {
            String raw = c.get("arguments").asString();
            JsonNode args;
            try {
                args = json.readTree(raw);
                args = args.isObject() ? args : null;
            } catch (RuntimeException e) {
                args = null;
            }
            calls.add(new ToolCall(c.get("id").asString(), c.get("name").asString(), args, raw));
        }
        var message = new Message(Message.Role.valueOf(rs.getString("role")), rs.getString("content"), calls,
                rs.getString("tool_call_id"), rs.getString("tool_name"), Message.Replay.parse(rs.getString("replay")));
        return new StoredMessage(rs.getString("task_id"), rs.getInt("seq"), rs.getInt("run"), message);
    }
}
