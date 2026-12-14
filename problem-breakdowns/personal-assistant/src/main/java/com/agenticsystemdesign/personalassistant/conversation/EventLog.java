package com.agenticsystemdesign.personalassistant.conversation;

import com.agenticsystemdesign.personalassistant.cell.Cell;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

/**
 * One user's conversation log, in the user's own database ({@link EventLogs#of}).
 *
 * <p>Guarantee: <b>seq order is commit order</b>. The next seq is taken with {@code UPDATE conversation ... RETURNING},
 * which holds the row's lock until commit, so a reader that saw seq N never later finds a smaller one committing.
 * A client that reconnects with {@code Last-Event-ID: N} replays {@link #after}{@code (N)} and misses nothing.
 */
public class EventLog {

    private final Cell cell;
    private final LiveStream live;
    private final JsonMapper json;

    EventLog(Cell cell, LiveStream live, JsonMapper json) {
        this.cell = cell;
        this.live = live;
        this.json = json;
    }

    /** Appends (or, for a dedupe key already used, returns the first append). Wakes the user's streams on commit. */
    public Event append(EventDraft draft) {
        return cell.tx().execute(status -> {
            // The conversation row's lock first: a concurrent append of the same key waits here, then finds it.
            cell.jdbc().sql("select last_seq from conversation where id = 1 for update").query(Long.class).single();
            Optional<Event> existing = byDedupeKey(draft.dedupeKey());
            if (existing.isPresent()) {
                return existing.get(); // a retried append: the first one stands
            }
            long seq = cell.jdbc().sql("update conversation set last_seq = last_seq + 1 where id = 1 returning last_seq")
                    .query(Long.class).single();
            cell.jdbc().sql("""
                            insert into events (seq, type, task_id, dedupe_key, payload)
                            values (:seq, :type, :task, :key, cast(:payload as jsonb))""")
                    .param("seq", seq).param("type", draft.type().wire()).param("task", draft.taskId())
                    .param("key", draft.dedupeKey()).param("payload", draft.payload().toString())
                    .update();
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        live.committed(cell.userId(), seq); // wake streams only once it is visible to them
                    }
                });
            }
            return byDedupeKey(draft.dedupeKey()).orElseThrow();
        });
    }

    public List<Event> after(long seq) {
        return cell.jdbc().sql("select * from events where seq > :after order by seq").param("after", seq)
                .query(this::row).list();
    }

    /** The last {@code n} events of these types, oldest first (the router's recent conversation). */
    public List<Event> last(int n, List<EventType> types) {
        return cell.jdbc().sql("""
                        select * from (select * from events where type in (:types) order by seq desc limit :n) recent
                        order by seq""")
                .param("types", types.stream().map(EventType::wire).toList()).param("n", n)
                .query(this::row).list();
    }

    public Optional<Event> byDedupeKey(String dedupeKey) {
        return cell.jdbc().sql("select * from events where dedupe_key = :k").param("k", dedupeKey)
                .query(this::row).optional();
    }

    private Event row(ResultSet rs, int n) throws SQLException {
        return new Event(rs.getLong("seq"), EventType.ofWire(rs.getString("type")), rs.getString("task_id"),
                json.readTree(rs.getString("payload")), rs.getTimestamp("created_at").toInstant());
    }
}
