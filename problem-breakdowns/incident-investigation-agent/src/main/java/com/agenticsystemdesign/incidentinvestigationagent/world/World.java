package com.agenticsystemdesign.incidentinvestigationagent.world;

import com.agenticsystemdesign.incidentinvestigationagent.world.Scenario.AlertSpec;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * The fake production Marlow Market runs in (schema {@code world}, written by batch inserts and copied by INSERT ...
 * SELECT): what its metrics, error tracker, logs, deploy and config history and repositories hold, per realm. The
 * agent never writes here; people (the demo, the evals) do.
 *
 * <p>Guarantees: an incident materialises deterministically (the same values relative to its alert in every realm);
 * a snapshot holds only rows at or before its cutoff (no fix commit, no postmortem); changing production needs an
 * OPERATE credential, which the investigation worker never holds.
 */
@Component
public class World {

    private static final int BATCH = 1000;
    /** Every table a realm has rows in, for {@link #snapshot}. */
    private static final List<String> TABLES = List.of("metric_samples", "error_events", "log_lines", "changes",
            "commits", "repo_files", "incidents", "source_faults");

    private final JdbcClient jdbc;
    private final JdbcTemplate batch;
    private final TransactionTemplate tx;
    private final JsonMapper json;
    private final WorldClock clock;
    private final ApplicationEventPublisher events;
    private final ScenarioLoader scenarios = new ScenarioLoader();

    World(JdbcClient jdbc, JdbcTemplate batch, TransactionTemplate tx, JsonMapper json, WorldClock clock,
              ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.batch = batch;
        this.tx = tx;
        this.json = json;
        this.clock = clock;
        this.events = events;
    }

    /** Materialises a scenario's signals, changes and commits around an alert at {@code alertAt} in {@code realm}. */
    public StartedIncident startIncident(String scenarioId, Instant alertAt, String realm) {
        return start(scenarioId, alertAt, realm, false);
    }

    /**
     * A demo start: the scenario in a live realm of its own ({@link Realm#newLive}), never one that already holds an
     * incident, so two starts can't mix their telemetry.
     *
     * @throws IllegalStateException if the new name is already in use (a start in the same millisecond drew the same
     *                               suffix): nothing is written, and starting again picks another name
     */
    public StartedIncident startInNewLiveRealm(String scenarioId, Instant alertAt) {
        return start(scenarioId, alertAt, Realm.newLive(alertAt), true);
    }

    StartedIncident start(String scenarioId, Instant alertAt, String realm, boolean newRealm) {
        Scenario s = scenarios.load(scenarioId);
        WorldRows rows = ScenarioMaterializer.incident(s, alertAt);
        tx.executeWithoutResult(status -> {
            if (newRealm) {
                // Serialised per name, so two starts that drew the same one can't both find it free.
                jdbc.sql("select 1 from pg_advisory_xact_lock(hashtext(:r))").param("r", realm)
                        .query(Integer.class).single();
                if (jdbc.sql("select exists (select 1 from world.incidents where realm = :r)").param("r", realm)
                        .query(Boolean.class).single()) {
                    throw new IllegalStateException("realm " + realm + " already holds an incident");
                }
            }
            write(realm, rows);
            jdbc.sql("""
                            insert into world.incidents (realm, scenario, alert_at) values (:r, :s, :t)
                            on conflict do nothing""")
                    .param("r", realm).param("s", scenarioId).param("t", ts(alertAt)).update();
            s.faults().forEach(f -> setFault(realm, SourceKind.valueOf(f.source().toUpperCase()), f.down()));
        });
        AlertSpec a = s.alert();
        // Unique per realm: two demo starts in the same second are two alerts, not one alert sent twice.
        String alertId = "alrt-%s-%d".formatted(scenarioId, alertAt.getEpochSecond())
                + (Realm.LIVE.equals(realm) ? "" : "-" + realm);
        String url = a.sourceUrl() == null ? null : a.sourceUrl().replace("{alert_id}", alertId);
        StartedIncident started = new StartedIncident(realm, scenarioId, alertAt, alertId, a.service(), a.metric(),
                a.summary(), url, a.slackChannel());
        events.publishEvent(started); // observability mode pushes the live realm's metrics and logs as they come due
        return started;
    }

    /** Adds the scenario's post-incident artifacts (fix commit, revert, postmortem) to its latest incident there. */
    public void resolveIncident(String realm, String scenarioId) {
        Instant alertAt = jdbc.sql("select max(alert_at) from world.incidents where realm = :r and scenario = :s")
                .param("r", realm).param("s", scenarioId).query(Timestamp.class).optional()
                .map(Timestamp::toInstant)
                .orElseThrow(() -> new IllegalArgumentException("No " + scenarioId + " incident in realm " + realm));
        WorldRows rows = ScenarioMaterializer.postIncident(scenarios.load(scenarioId), alertAt);
        tx.executeWithoutResult(status -> write(realm, rows));
    }

    /**
     * Rolls a change back, as an operator would.
     *
     * @throws CredentialRefusedException unless {@code token} is an OPERATE credential
     */
    public void operatorRollback(String token, String realm, String changeId) {
        String scope = jdbc.sql("select scope from world.credentials where token = :t").param("t", token)
                .query(String.class).optional().orElse("NONE");
        if (!"OPERATE".equals(scope)) {
            throw new CredentialRefusedException("rollback needs an OPERATE credential; this one is " + scope);
        }
        Instant now = clock.now();
        tx.executeWithoutResult(status -> {
            int rolledBack = jdbc.sql("""
                            insert into world.changes (realm, change_id, kind, service, ts, author, summary, ref,
                                                       before, after)
                            select realm, 'RB-' || change_id, kind, service, :now, 'on-call-operator',
                                   'Rollback of ' || change_id || ': ' || summary, ref, after, before
                            from world.changes where realm = :r and change_id = :c""")
                    .param("now", ts(now)).param("r", realm).param("c", changeId).update();
            if (rolledBack == 0) {
                throw new IllegalArgumentException("No change " + changeId + " in realm " + realm);
            }
            jdbc.sql("""
                            insert into world.operator_actions (realm, action, target, by_token, at)
                            values (:r, 'ROLLBACK', :c, :t, :now)""")
                    .param("r", realm).param("c", changeId).param("t", token.substring(0, 14) + "...")
                    .param("now", ts(now)).update();
        });
    }

    /** Takes a source system down (it answers UNAVAILABLE) or brings it back, in one realm. */
    public void setFault(String realm, SourceKind source, boolean down) {
        jdbc.sql("""
                        insert into world.source_faults (realm, source, down) values (:r, :s, :d)
                        on conflict (realm, source) do update set down = excluded.down""")
                .param("r", realm).param("s", source.key()).param("d", down).update();
    }

    /** Copies {@code fromRealm}'s rows with {@code ts <= cutoff} into {@code toRealm} (replacing what it held). */
    public void snapshot(String fromRealm, String toRealm, Instant cutoff) {
        if (fromRealm.equals(toRealm)) {
            throw new IllegalArgumentException("a snapshot needs a realm of its own");
        }
        tx.executeWithoutResult(status -> {
            for (String table : TABLES) {
                jdbc.sql("delete from world." + table + " where realm = :to").param("to", toRealm).update();
            }
            copy("metric_samples", "series, service, ts, value", "ts <= :cutoff", fromRealm, toRealm, cutoff);
            copy("error_events", "project, fingerprint, exception, message, stack, release, ts", "ts <= :cutoff",
                    fromRealm, toRealm, cutoff);
            copy("log_lines", "stream, level, ts, message, fields", "ts <= :cutoff", fromRealm, toRealm, cutoff);
            copy("changes", "change_id, kind, service, ts, author, summary, ref, before, after", "ts <= :cutoff",
                    fromRealm, toRealm, cutoff);
            copy("commits", "repo, sha, parent, ts, message, diff", "ts <= :cutoff", fromRealm, toRealm, cutoff);
            // A file belongs to its revision: none from a commit after the cutoff.
            copy("repo_files", "repo, sha, path, content", """
                    not exists (select 1 from world.commits c where c.realm = :from and c.repo = repo_files.repo
                                and c.sha = repo_files.sha and c.ts > :cutoff)""", fromRealm, toRealm, cutoff);
            copy("incidents", "scenario, alert_at", "alert_at <= :cutoff", fromRealm, toRealm, cutoff);
            copy("source_faults", "source, down", "true", fromRealm, toRealm, cutoff);
        });
    }

    /** Deletes every row of a realm (a replay's staging copy, once its snapshot is cut). Never the live realm. */
    public void dropRealm(String realm) {
        if (Realm.isLive(realm)) {
            throw new IllegalArgumentException("a live realm is never dropped");
        }
        tx.executeWithoutResult(status -> {
            for (String table : TABLES) {
                jdbc.sql("delete from world." + table + " where realm = :r").param("r", realm).update();
            }
            jdbc.sql("delete from world.operator_actions where realm = :r").param("r", realm).update();
        });
    }

    /**
     * The live world alerts arrive in: the newest live realm with an incident ({@code live} if none). Newest by alert
     * time, then by start order (two starts at one instant, under a pinned clock, go by which was written last).
     */
    public String currentLiveRealm() {
        return jdbc.sql("""
                        select realm from world.incidents where realm = :live or realm like :generations
                        order by alert_at desc, id desc limit 1""")
                .param("live", Realm.LIVE).param("generations", Realm.LIVE + "-%")
                .query(String.class).optional().orElse(Realm.LIVE);
    }

    public List<String> scenarios() {
        return scenarios.ids();
    }

    public Scenario scenario(String id) {
        return scenarios.load(id);
    }

    private void copy(String table, String columns, String where, String from, String to, Instant cutoff) {
        jdbc.sql("insert into world.%s (realm, %s) select :to, %s from world.%s where realm = :from and (%s)"
                        .formatted(table, columns, columns, table, where))
                .param("to", to).param("from", from).param("cutoff", ts(cutoff)).update();
    }

    private void write(String realm, WorldRows rows) {
        insert("insert into world.metric_samples (realm, service, series, ts, value) values (?, ?, ?, ?, ?)",
                rows.metrics(), m -> new Object[] {realm, m.service(), m.series(), ts(m.ts()), m.value()});
        insert("""
                        insert into world.error_events (realm, project, fingerprint, exception, message, stack,
                                                        release, ts) values (?, ?, ?, ?, ?, ?, ?, ?)""",
                rows.errors(), e -> new Object[] {realm, e.project(), e.fingerprint(), e.exception(), e.message(),
                        e.stack(), e.release(), ts(e.ts())});
        insert("""
                        insert into world.log_lines (realm, stream, level, ts, message, fields)
                        values (?, ?, ?, ?, ?, cast(? as jsonb))""",
                rows.logs(), l -> new Object[] {realm, l.stream(), l.level(), ts(l.ts()), l.message(),
                        json.writeValueAsString(l.fields())});
        // A scenario started again in the same realm (the demo, twice) moves its changes and commits to the new time.
        insert("""
                        insert into world.changes (realm, change_id, kind, service, ts, author, summary, ref, before,
                                                   after) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        on conflict (realm, change_id) do update set ts = excluded.ts""",
                rows.changes(), c -> new Object[] {realm, c.changeId(), c.kind(), c.service(), ts(c.ts()), c.author(),
                        c.summary(), c.ref(), c.before(), c.after()});
        insert("""
                        insert into world.commits (realm, repo, sha, parent, ts, message, diff)
                        values (?, ?, ?, ?, ?, ?, ?) on conflict (realm, repo, sha) do update set ts = excluded.ts""",
                rows.commits(), c -> new Object[] {realm, c.repo(), c.sha(), c.parent(), ts(c.ts()), c.message(),
                        c.diff()});
        insert("""
                        insert into world.repo_files (realm, repo, sha, path, content) values (?, ?, ?, ?, ?)
                        on conflict do nothing""",
                rows.files(), f -> new Object[] {realm, f.repo(), f.sha(), f.path(), f.content()});
    }

    private <T> void insert(String sql, List<T> rows, Function<T, Object[]> values) {
        for (int i = 0; i < rows.size(); i += BATCH) {
            List<Object[]> chunk = new ArrayList<>();
            for (T row : rows.subList(i, Math.min(rows.size(), i + BATCH))) {
                chunk.add(values.apply(row));
            }
            batch.batchUpdate(sql, chunk);
        }
    }

    private static Timestamp ts(Instant instant) {
        return Timestamp.from(instant);
    }
}
