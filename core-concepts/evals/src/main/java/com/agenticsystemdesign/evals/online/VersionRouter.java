package com.agenticsystemdesign.evals.online;

import com.agenticsystemdesign.evals.agent.SystemVersion;
import com.agenticsystemdesign.evals.agent.VersionCatalog;
import com.agenticsystemdesign.evals.online.Experiments.Experiment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Which version answers a customer. Guarantee: within an experiment a customer stays on one version. The first
 * conversation decides the arm ({@link Bucketing}) and stores it; every later one reads the stored arm, so changing
 * the candidate's percentage moves only customers who haven't been seen yet, and two first conversations racing
 * for one customer still agree (insert-if-absent, then read). Outside an experiment, the baseline serves.
 */
@Component
public class VersionRouter {

    static final String DEFAULT_VERSION = "v1-baseline";

    /**
     * Where one conversation goes.
     *
     * @param experimentId null outside an experiment (then {@code arm} and {@code shadow} are null)
     * @param shadow       the version to run in the shadow of this conversation, or null
     */
    public record Route(String experimentId, Bucketing.Arm arm, SystemVersion version, SystemVersion shadow) { }

    private final Experiments experiments;
    private final VersionCatalog versions;
    private final JdbcClient jdbc;

    public VersionRouter(Experiments experiments, VersionCatalog versions, JdbcClient jdbc) {
        this.experiments = experiments;
        this.versions = versions;
        this.jdbc = jdbc;
    }

    public Route route(String customerId) {
        Experiment e = experiments.active().orElse(null);
        if (e == null) {
            return new Route(null, null, versions.get(DEFAULT_VERSION), null);
        }
        Bucketing.Arm first = Bucketing.arm(e.experimentId(), customerId, e.candidatePct());
        jdbc.sql("""
                        insert into assignments (experiment_id, customer_id, arm, version_id) values (?, ?, ?, ?)
                        on conflict (experiment_id, customer_id) do nothing""")
                .params(e.experimentId(), customerId, first.name(), version(e, first).id()).update();
        Bucketing.Arm arm = Bucketing.Arm.valueOf(jdbc.sql(
                        "select arm from assignments where experiment_id = ? and customer_id = ?")
                .params(e.experimentId(), customerId).query(String.class).single());
        return new Route(e.experimentId(), arm, version(e, arm), e.shadow());
    }

    private static SystemVersion version(Experiment e, Bucketing.Arm arm) {
        return arm == Bucketing.Arm.CANDIDATE ? e.candidate() : e.baseline();
    }
}
