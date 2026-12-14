package com.agenticsystemdesign.incidentinvestigationagent.slack;

import com.agenticsystemdesign.incidentinvestigationagent.world.WorldClock;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * A Slack workspace in a table ({@code world.slack_messages}): enough to post, thread and read back. A ts is
 * Slack's {@code seconds.micros} from the world clock, kept strictly increasing so it is unique.
 */
@Component
public class FakeSlack implements Slack {

    private static final TypeReference<Map<String, Object>> METADATA = new TypeReference<>() { };

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final WorldClock clock;
    private final AtomicLong lastMicros = new AtomicLong();

    FakeSlack(JdbcClient jdbc, JsonMapper json, WorldClock clock) {
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
    }

    @Override
    public String post(String channel, String threadTs, String text, Map<String, Object> metadata) {
        Instant now = clock.now();
        long micros = lastMicros.updateAndGet(last -> Math.max(last + 1,
                now.getEpochSecond() * 1_000_000 + now.getNano() / 1_000));
        String ts = "%d.%06d".formatted(micros / 1_000_000, micros % 1_000_000);
        jdbc.sql("""
                        insert into world.slack_messages (ts, channel, thread_ts, text, metadata, created_at)
                        values (:ts, :c, :thread, :text, cast(:meta as jsonb), :at)""")
                .param("ts", ts).param("c", channel).param("thread", threadTs).param("text", text)
                .param("meta", json.writeValueAsString(metadata == null ? Map.of() : metadata))
                .param("at", java.sql.Timestamp.from(now)).update();
        return ts;
    }

    @Override
    public List<SlackMessage> replies(String channel, String threadTs) {
        return jdbc.sql("""
                        select channel, ts, thread_ts, text, metadata::text, created_at from world.slack_messages
                        where channel = :c and (ts = :t or thread_ts = :t) order by ts""")
                .param("c", channel).param("t", threadTs).query(this::message).list();
    }

    @Override
    public List<SlackMessage> history(String channel, int limit) {
        return jdbc.sql("""
                        select channel, ts, thread_ts, text, metadata::text, created_at from world.slack_messages
                        where channel = :c and thread_ts is null order by ts desc limit :n""")
                .param("c", channel).param("n", limit).query(this::message).list();
    }

    private SlackMessage message(ResultSet rs, int n) throws SQLException {
        return new SlackMessage(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                json.readValue(rs.getString(5), METADATA), rs.getTimestamp(6).toInstant());
    }
}
