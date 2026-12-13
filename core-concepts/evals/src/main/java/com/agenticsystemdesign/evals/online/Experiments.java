package com.agenticsystemdesign.evals.online;

import com.agenticsystemdesign.evals.agent.SystemVersion;
import com.agenticsystemdesign.evals.agent.VersionCatalog;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.json.JsonMapper;

/**
 * Online experiments: which version serves (baseline), which is tried on a share of customers (candidate), and
 * which, if any, runs in the shadow of every request. Guarantee: at most one experiment is active (a partial unique
 * index holds it, so two concurrent starts can't both win), and each one stores the full {@link SystemVersion}s it
 * ran, prompt text included, so results always name exactly what served them.
 */
@Component
public class Experiments {

    /** One experiment, with the versions it was started with. {@code shadow} may be null. */
    public record Experiment(String experimentId, SystemVersion baseline, SystemVersion candidate,
                             int candidatePct, SystemVersion shadow, boolean active) { }

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final TransactionOperations tx;
    private final VersionCatalog versions;

    public Experiments(JdbcClient jdbc, JsonMapper json, TransactionOperations tx, VersionCatalog versions) {
        this.jdbc = jdbc;
        this.json = json;
        this.tx = tx;
        this.versions = versions;
    }

    /**
     * Starts an experiment by version names (from versions.yaml) and makes it the active one: the one before it
     * stops, in the same transaction.
     *
     * @param shadow a version to run on a copy of every request, or null
     * @throws IllegalArgumentException for an unknown version name or a percentage outside 0..100
     */
    public Experiment start(String baseline, String candidate, int candidatePct, String shadow) {
        requirePct(candidatePct);
        Experiment e = new Experiment("exp-" + UUID.randomUUID().toString().substring(0, 8), versions.get(baseline),
                versions.get(candidate), candidatePct, shadow == null || shadow.isBlank() ? null : versions.get(shadow),
                true);
        tx.executeWithoutResult(status -> {
            jdbc.sql("update experiments set active = false where active").update();
            jdbc.sql("""
                            insert into experiments (experiment_id, baseline, candidate, candidate_pct, shadow)
                            values (?, cast(? as jsonb), cast(? as jsonb), ?, cast(? as jsonb))""")
                    .params(e.experimentId(), json.writeValueAsString(e.baseline()),
                            json.writeValueAsString(e.candidate()), candidatePct,
                            e.shadow() == null ? null : json.writeValueAsString(e.shadow()))
                    .update();
        });
        return e;
    }

    /**
     * Changes the candidate's share for customers not yet assigned. Customers already assigned keep their arm
     * (see {@link VersionRouter}).
     *
     * @throws java.util.NoSuchElementException for an unknown experiment
     */
    public Experiment setCandidatePct(String experimentId, int candidatePct) {
        requirePct(candidatePct);
        int n = jdbc.sql("update experiments set candidate_pct = ? where experiment_id = ?")
                .params(candidatePct, experimentId).update();
        if (n == 0) {
            throw new java.util.NoSuchElementException("no experiment " + experimentId);
        }
        return get(experimentId).orElseThrow();
    }

    /** Stops an experiment: new conversations go to the baseline version outside any experiment. */
    public void stop(String experimentId) {
        jdbc.sql("update experiments set active = false where experiment_id = ?").param(experimentId).update();
    }

    public Optional<Experiment> active() {
        return jdbc.sql(SELECT + " where active").query((rs, n) -> experiment(rs)).optional();
    }

    public Optional<Experiment> get(String experimentId) {
        return jdbc.sql(SELECT + " where experiment_id = ?").param(experimentId).query((rs, n) -> experiment(rs))
                .optional();
    }

    private static final String SELECT = """
            select experiment_id, baseline::text as baseline, candidate::text as candidate, candidate_pct,
                   shadow::text as shadow, active
            from experiments""";

    private Experiment experiment(java.sql.ResultSet rs) throws java.sql.SQLException {
        String shadow = rs.getString("shadow");
        return new Experiment(rs.getString("experiment_id"), version(rs.getString("baseline")),
                version(rs.getString("candidate")), rs.getInt("candidate_pct"),
                shadow == null ? null : version(shadow), rs.getBoolean("active"));
    }

    private SystemVersion version(String text) {
        return json.readValue(text, SystemVersion.class);
    }

    private static void requirePct(int pct) {
        if (pct < 0 || pct > 100) {
            throw new IllegalArgumentException("candidatePct must be 0..100, not " + pct);
        }
    }
}
