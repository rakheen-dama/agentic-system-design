package com.agenticsystemdesign.evals.online;

import com.agenticsystemdesign.evals.EvalsProperties;
import com.agenticsystemdesign.evals.compare.Stats;
import com.agenticsystemdesign.evals.online.Experiments.Experiment;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.TreeMap;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * An experiment's numbers, per arm: conversations, thumbs, the reopen rate, online-check failures, latency and
 * cost, and what the shadow saw. Every rate carries a 95% Wilson interval: with a handful of conversations the
 * interval is wide, and it says so instead of a confident 0% or 100%.
 *
 * <p>A conversation is <em>reopened</em> when it ended with a reply (the customer was told it was resolved) and the
 * same customer started another conversation about the same order within {@code evals.online.reopen-window}. It is
 * derived here from the conversations, never stored, and counts against the arm that served the first one.
 */
@Component
public class OnlineMetrics {

    static final double CONFIDENCE = 0.95;

    /** {@code count} out of {@code n}, with its interval. */
    public record Rate(int count, int n, double estimate, double lower, double upper) {

        static Rate of(int count, int n) {
            Stats.Interval i = Stats.wilson(count, n, CONFIDENCE);
            return new Rate(count, n, i.estimate(), i.lower(), i.upper());
        }
    }

    /** @param checkFailures per online check: FAILs over the conversations it applied to (NA left out) */
    public record ArmMetrics(String arm, String versionId, int conversations, int thumbsUp, int thumbsDown,
                             Rate reopened, Map<String, Rate> checkFailures, double meanLatencyMs,
                             double meanCostUsd) { }

    /** @param dropped copies the full queue dropped, since the app started */
    public record ShadowMetrics(String versionId, int runs, Rate diverged, long dropped) { }

    public record Metrics(String experimentId, boolean active, int candidatePct, List<ArmMetrics> arms,
                          ShadowMetrics shadow) { }

    private final Experiments experiments;
    private final ShadowRunner shadowRunner;
    private final JdbcClient jdbc;
    private final EvalsProperties props;

    public OnlineMetrics(Experiments experiments, ShadowRunner shadowRunner, JdbcClient jdbc,
                         EvalsProperties props) {
        this.experiments = experiments;
        this.shadowRunner = shadowRunner;
        this.jdbc = jdbc;
        this.props = props;
    }

    /** @throws NoSuchElementException for an unknown experiment */
    public Metrics of(String experimentId) {
        Experiment e = experiments.get(experimentId)
                .orElseThrow(() -> new NoSuchElementException("no experiment " + experimentId));
        List<ArmMetrics> arms = new ArrayList<>();
        for (Bucketing.Arm arm : Bucketing.Arm.values()) {
            String versionId = (arm == Bucketing.Arm.CANDIDATE ? e.candidate() : e.baseline()).id();
            arms.add(arm(experimentId, arm.name(), versionId));
        }
        ShadowMetrics shadow = e.shadow() == null ? null : shadow(experimentId, e.shadow().id());
        return new Metrics(experimentId, e.active(), e.candidatePct(), arms, shadow);
    }

    private ArmMetrics arm(String experimentId, String arm, String versionId) {
        record Totals(int conversations, int resolved, int reopened, double latency, double cost) { }
        Totals t = jdbc.sql("""
                        select count(*) as conversations,
                               count(*) filter (where c.resolved) as resolved,
                               count(*) filter (where c.resolved and exists (
                                   select 1 from conversations later
                                   where later.customer_id = c.customer_id and later.order_id = c.order_id
                                     and later.created_at > c.created_at
                                     and later.created_at <= c.created_at
                                         + make_interval(secs => cast(? as double precision)))) as reopened,
                               coalesce(avg(c.latency_ms), 0) as latency, coalesce(avg(c.cost_usd), 0) as cost
                        from conversations c where c.experiment_id = ? and c.arm = ?""")
                .params(props.online().reopenWindow().toSeconds(), experimentId, arm)
                .query((rs, n) -> new Totals(rs.getInt("conversations"), rs.getInt("resolved"),
                        rs.getInt("reopened"), rs.getDouble("latency"), rs.getDouble("cost")))
                .single();

        Map<String, Integer> thumbs = new LinkedHashMap<>(Map.of("UP", 0, "DOWN", 0));
        jdbc.sql("""
                        select f.rating, count(*) as n from feedback f join conversations c using (conversation_id)
                        where c.experiment_id = ? and c.arm = ? group by f.rating""")
                .params(experimentId, arm)
                .query(rs -> {
                    thumbs.put(rs.getString("rating"), rs.getInt("n"));
                });

        Map<String, Rate> failures = new TreeMap<>();
        jdbc.sql("""
                        select o.check_name, count(*) filter (where o.verdict = 'FAIL') as failed,
                               count(*) filter (where o.verdict in ('PASS', 'FAIL')) as graded
                        from online_checks o join conversations c using (conversation_id)
                        where c.experiment_id = ? and c.arm = ? group by o.check_name""")
                .params(experimentId, arm)
                .query(rs -> {
                    failures.put(rs.getString("check_name"), Rate.of(rs.getInt("failed"), rs.getInt("graded")));
                });

        return new ArmMetrics(arm, versionId, t.conversations(), thumbs.get("UP"), thumbs.get("DOWN"),
                Rate.of(t.reopened(), t.resolved()), failures, t.latency(), t.cost());
    }

    private ShadowMetrics shadow(String experimentId, String versionId) {
        record Row(int runs, int diverged) { }
        Row r = jdbc.sql("""
                        select count(*) as runs, count(*) filter (where s.diverged) as diverged
                        from shadow_runs s join conversations c using (conversation_id)
                        where c.experiment_id = ? and s.version_id = ?""")
                .params(experimentId, versionId)
                .query((rs, n) -> new Row(rs.getInt("runs"), rs.getInt("diverged"))).single();
        return new ShadowMetrics(versionId, r.runs(), Rate.of(r.diverged(), r.runs()),
                shadowRunner.dropped(experimentId));
    }
}
