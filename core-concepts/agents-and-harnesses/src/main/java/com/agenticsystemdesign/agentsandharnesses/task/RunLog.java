package com.agenticsystemdesign.agentsandharnesses.task;

import com.agenticsystemdesign.agentsandharnesses.gateway.Message;
import com.agenticsystemdesign.agentsandharnesses.gateway.RunScope;
import com.agenticsystemdesign.agentsandharnesses.gateway.ToolCall;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * The durable conversation. Every completed exchange (the model's turn and the results of its tool calls) is
 * written here in one transaction, so a replacement worker can rebuild exactly the conversation the last one had.
 * The append is fenced: it locks the task row and checks the writer still holds the current attempt.
 */
@Component
public class RunLog {

    private static final TypeReference<List<ToolCall>> CALLS = new TypeReference<>() { };

    private final JdbcClient db;
    private final TransactionTemplate tx;
    private final JsonMapper json;

    public RunLog(JdbcClient db, TransactionTemplate tx, JsonMapper json) {
        this.db = db;
        this.tx = tx;
        this.json = json;
    }

    /** One message as stored, with its place in the run. */
    public record Logged(int seq, Message message, int attempt, String worker, Instant at) { }

    /** Appends the messages as one unit, or throws {@link LeaseLostException} if this worker lost the task. */
    public void append(RunScope scope, List<Message> messages) {
        tx.executeWithoutResult(status -> {
            Integer attempt = db.sql("select attempt from tasks where id = ? and status = 'RUNNING' for update")
                    .param(scope.taskId()).query(Integer.class).optional().orElse(null);
            if (attempt == null || attempt != scope.attempt()) {
                throw new LeaseLostException(scope.taskId(), scope.attempt());
            }
            int seq = db.sql("select coalesce(max(seq), 0) from run_messages where task_id = ?")
                    .param(scope.taskId()).query(Integer.class).single();
            for (Message m : messages) {
                db.sql("""
                        insert into run_messages (task_id, seq, role, content, tool_calls, tool_call_id, tool_name,
                                                  attempt, worker)
                        values (?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                        .params(scope.taskId(), ++seq, m.role().name(), m.content(),
                                m.hasToolCalls() ? json.writeValueAsString(m.toolCalls()) : null,
                                m.toolCallId(), m.toolName(), scope.attempt(), scope.worker())
                        .update();
            }
        });
    }

    public List<Logged> load(String taskId) {
        return db.sql("select * from run_messages where task_id = ? order by seq").param(taskId)
                .query((rs, row) -> {
                    String calls = rs.getString("tool_calls");
                    Message m = new Message(Message.Role.valueOf(rs.getString("role")), rs.getString("content"),
                            calls == null ? List.of() : json.readValue(calls, CALLS),
                            rs.getString("tool_call_id"), rs.getString("tool_name"));
                    return new Logged(rs.getInt("seq"), m, rs.getInt("attempt"), rs.getString("worker"),
                            rs.getTimestamp("created_at").toInstant());
                }).list();
    }

    public List<Message> messages(String taskId) {
        return load(taskId).stream().map(Logged::message).toList();
    }
}
