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
import tools.jackson.databind.node.ObjectNode;

/** {@link TaskStore} on the user's database. Tool calls are stored as their raw arguments (what the model wrote). */
class JdbcTaskStore implements TaskStore {

    private final Cell cell;
    private final JsonMapper json;

    JdbcTaskStore(Cell cell, JsonMapper json) {
        this.cell = cell;
        this.json = json;
    }

    @Override
    public Task create(String taskId, String goal) {
        cell.jdbc().sql("insert into tasks (task_id, goal, status) values (:id, :g, 'RUNNING') on conflict do nothing")
                .param("id", taskId).param("g", goal).update();
        return find(taskId).orElseThrow();
    }

    @Override
    public Optional<Task> find(String taskId) {
        return cell.jdbc().sql("select * from tasks where task_id = :id").param("id", taskId)
                .query(this::task).optional();
    }

    @Override
    public List<Task> recent(int limit) {
        return cell.jdbc().sql("select * from tasks order by updated_at desc limit :n").param("n", limit)
                .query(this::task).list();
    }

    @Override
    public void update(String taskId, TaskStatus status, String summary) {
        cell.jdbc().sql("""
                        update tasks set status = :s, summary = coalesce(:sum, summary), updated_at = now()
                        where task_id = :id""")
                .param("id", taskId).param("s", status.name()).param("sum", summary).update();
    }

    @Override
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
            insert(taskId, run, "USER", "", "[]", null, "run-marker", "run:" + runKey);
            return run;
        });
    }

    @Override
    public int append(String taskId, int run, Message m, String dedupeKey) {
        return cell.tx().execute(status -> {
            var existing = cell.jdbc().sql("select seq from task_messages where task_id = :id and dedupe_key = :k")
                    .param("id", taskId).param("k", dedupeKey).query(Integer.class).optional();
            if (existing.isPresent()) {
                return existing.get();
            }
            return insert(taskId, run, m.role().name(), m.content(), toolCalls(m.toolCalls()), m.toolCallId(),
                    m.toolName(), dedupeKey);
        });
    }

    @Override
    public List<StoredMessage> history(String taskId) {
        return cell.jdbc().sql("""
                        select * from task_messages where task_id = :id and coalesce(tool_name, '') <> 'run-marker'
                        order by seq""")
                .param("id", taskId).query(this::message).list();
    }

    @Override
    public String saveArtifact(String taskId, String url, String content) {
        String ref = "page-" + UUID.randomUUID().toString().substring(0, 8);
        cell.jdbc().sql("insert into artifacts (ref, task_id, url, content) values (:r, :t, :u, :c)")
                .param("r", ref).param("t", taskId).param("u", url).param("c", content).update();
        return ref;
    }

    @Override
    public Optional<String> readArtifact(String ref, int offset, int length) {
        return cell.jdbc().sql("select content from artifacts where ref = :r").param("r", ref)
                .query(String.class).optional()
                .map(c -> offset >= c.length() ? "" : c.substring(Math.max(0, offset),
                        Math.min(c.length(), Math.max(0, offset) + length)));
    }

    private int insert(String taskId, int run, String role, String content, String toolCalls, String toolCallId,
                       String toolName, String dedupeKey) {
        int seq = cell.jdbc().sql("select coalesce(max(seq), 0) + 1 from task_messages where task_id = :id")
                .param("id", taskId).query(Integer.class).single();
        cell.jdbc().sql("""
                        insert into task_messages (task_id, seq, run, role, content, tool_calls, tool_call_id,
                                                   tool_name, dedupe_key)
                        values (:id, :seq, :run, :role, :content, cast(:calls as jsonb), :callId, :tool, :key)""")
                .param("id", taskId).param("seq", seq).param("run", run).param("role", role)
                .param("content", content).param("calls", toolCalls).param("callId", toolCallId)
                .param("tool", toolName).param("key", dedupeKey).update();
        return seq;
    }

    private String toolCalls(List<ToolCall> calls) {
        ArrayNode array = json.createArrayNode();
        for (ToolCall c : calls) {
            ObjectNode node = array.addObject();
            node.put("id", c.id());
            node.put("name", c.name());
            node.put("arguments", c.rawArguments() != null ? c.rawArguments()
                    : c.arguments() == null ? "" : c.arguments().toString());
        }
        return array.toString();
    }

    private Task task(ResultSet rs, int n) throws SQLException {
        return new Task(rs.getString("task_id"), rs.getString("goal"), rs.getString("summary"),
                TaskStatus.valueOf(rs.getString("status")), rs.getInt("runs"),
                rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant());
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
        var role = Message.Role.valueOf(rs.getString("role"));
        var message = new Message(role, rs.getString("content"), calls, rs.getString("tool_call_id"),
                rs.getString("tool_name"));
        return new StoredMessage(rs.getString("task_id"), rs.getInt("seq"), rs.getInt("run"), message);
    }
}
