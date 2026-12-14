package com.agenticsystemdesign.incidentinvestigationagent.sources;

import com.agenticsystemdesign.incidentinvestigationagent.world.CredentialRefusedException;
import com.agenticsystemdesign.incidentinvestigationagent.world.Realm;
import com.agenticsystemdesign.incidentinvestigationagent.world.SourceKind;
import com.agenticsystemdesign.incidentinvestigationagent.world.WorldClock;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * The fake source systems: SQL over schema {@code world}, filtered by realm and cut at the realm's clock
 * ({@code ts <= asOf} on every query). Each call first checks the credential (READ scope) and the realm's faults.
 */
public class FakeSources implements Sources {

    private static final TypeReference<Map<String, String>> FIELDS = new TypeReference<>() { };

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final WorldClock clock;
    private final Realm realm;
    private final SourceCredential credential;

    public FakeSources(JdbcClient jdbc, JsonMapper json, WorldClock clock, Realm realm, SourceCredential credential) {
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
        this.realm = realm;
        this.credential = credential;
    }

    @Override
    public List<Sample> metrics(String service, String metric, Instant from, Instant to) {
        Instant asOf = open(SourceKind.METRICS);
        return jdbc.sql("""
                        select ts, value from world.metric_samples
                        where realm = :r and service = :s and series = :m and ts >= :from and ts <= :to and ts <= :asOf
                        order by ts""")
                .param("r", realm.id()).param("s", service).param("m", metric).param("from", ts(from))
                .param("to", ts(to)).param("asOf", ts(asOf))
                .query((rs, n) -> new Sample(rs.getTimestamp(1).toInstant(), rs.getDouble(2))).list();
    }

    @Override
    public List<ErrorEvent> errors(String project, Instant from, Instant to) {
        Instant asOf = open(SourceKind.ERRORS);
        return jdbc.sql("""
                        select project, fingerprint, exception, message, stack, release, ts from world.error_events
                        where realm = :r and project = :p and ts >= :from and ts <= :to and ts <= :asOf
                        order by ts""")
                .param("r", realm.id()).param("p", project).param("from", ts(from)).param("to", ts(to))
                .param("asOf", ts(asOf))
                .query((rs, n) -> new ErrorEvent(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getTimestamp(7).toInstant()))
                .list();
    }

    @Override
    public LogPage logs(String stream, String contains, String level, Instant from, Instant to, int limit) {
        Instant asOf = open(SourceKind.LOGS);
        String where = """
                where realm = :r and stream = :s and ts >= :from and ts <= :to and ts <= :asOf
                  and (cast(:levels as text) is null or upper(level) = any(string_to_array(:levels, ',')))
                  and (cast(:contains as text) is null or position(lower(:contains) in lower(message)) > 0)""";
        long total = jdbc.sql("select count(*) from world.log_lines " + where)
                .params(params(stream, contains, level, from, to, asOf)).query(Long.class).single();
        List<LogLine> lines = jdbc.sql("select stream, level, ts, message, fields::text from world.log_lines "
                        + where + " order by ts, id limit :limit")
                .params(params(stream, contains, level, from, to, asOf)).param("limit", limit)
                .query(this::logLine).list();
        return new LogPage(lines, total, total > lines.size());
    }

    @Override
    public List<Change> changes(String service, Instant from, Instant to) {
        Instant asOf = open(SourceKind.CHANGES);
        return jdbc.sql("""
                        select change_id, kind, service, ts, author, summary, ref, before, after from world.changes
                        where realm = :r and (cast(:s as text) is null or service = :s)
                          and ts >= :from and ts <= :to and ts <= :asOf
                        order by ts""")
                .param("r", realm.id()).param("s", service).param("from", ts(from)).param("to", ts(to))
                .param("asOf", ts(asOf))
                .query((rs, n) -> new Change(rs.getString(1), rs.getString(2), rs.getString(3),
                        rs.getTimestamp(4).toInstant(), rs.getString(5), rs.getString(6), rs.getString(7),
                        rs.getString(8), rs.getString(9)))
                .list();
    }

    @Override
    public Optional<Commit> commitDiff(String repo, String sha) {
        Instant asOf = open(SourceKind.CODE);
        return jdbc.sql("""
                        select repo, sha, parent, ts, message, diff from world.commits
                        where realm = :r and repo = :repo and sha = :sha and ts <= :asOf""")
                .param("r", realm.id()).param("repo", repo).param("sha", sha).param("asOf", ts(asOf))
                .query((rs, n) -> new Commit(rs.getString(1), rs.getString(2), rs.getString(3),
                        rs.getTimestamp(4).toInstant(), rs.getString(5), rs.getString(6)))
                .optional();
    }

    @Override
    public Map<String, String> repoFiles(String repo, String sha) {
        Instant asOf = open(SourceKind.CODE);
        Map<String, String> files = new LinkedHashMap<>();
        jdbc.sql("""
                        select path, content from world.repo_files f
                        where realm = :r and repo = :repo and sha = :sha
                          and not exists (select 1 from world.commits c where c.realm = f.realm and c.repo = f.repo
                                          and c.sha = f.sha and c.ts > :asOf)
                        order by path""")
                .param("r", realm.id()).param("repo", repo).param("sha", sha).param("asOf", ts(asOf))
                .query((rs, n) -> files.put(rs.getString(1), rs.getString(2))).list();
        return files;
    }

    /**
     * Checks the credential and the source's fault; returns the instant this query stops at. Observability mode calls
     * it too: the READ credential and an injected fault hold whichever system answers.
     */
    public Instant open(SourceKind source) {
        String scope = jdbc.sql("select scope from world.credentials where token = :t")
                .param("t", credential.token()).query(String.class).optional()
                .orElseThrow(() -> new CredentialRefusedException("unknown credential"));
        if (!"READ".equals(scope) && !"OPERATE".equals(scope)) {
            throw new CredentialRefusedException("credential can't read");
        }
        boolean down = jdbc.sql("select down from world.source_faults where realm = :r and source = :s")
                .param("r", realm.id()).param("s", source.key()).query(Boolean.class).optional().orElse(false);
        if (down) {
            throw new SourceUnavailableException(source, source.key() + " is not answering (realm " + realm.id()
                    + ")");
        }
        return realm.asOf(clock.now());
    }

    private Map<String, Object> params(String stream, String contains, String level, Instant from, Instant to,
                                       Instant asOf) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("r", realm.id());
        p.put("s", stream);
        p.put("contains", contains == null || contains.isBlank() ? null : contains);
        p.put("levels", level == null || level.isBlank() ? null : String.join(",", LogLevel.spellings(level)));
        p.put("from", ts(from));
        p.put("to", ts(to));
        p.put("asOf", ts(asOf));
        return p;
    }

    private LogLine logLine(ResultSet rs, int n) throws SQLException {
        return new LogLine(rs.getString(1), rs.getString(2), rs.getTimestamp(3).toInstant(), rs.getString(4),
                json.readValue(rs.getString(5), FIELDS));
    }

    private static Timestamp ts(Instant instant) {
        return Timestamp.from(instant);
    }
}
