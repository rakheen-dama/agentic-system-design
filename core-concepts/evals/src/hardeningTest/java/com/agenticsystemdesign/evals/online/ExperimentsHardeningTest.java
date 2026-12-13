package com.agenticsystemdesign.evals.online;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.evals.EvalsTest;
import com.agenticsystemdesign.evals.shop.ShopSeeder;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;

/** At most one experiment is active; with none, the baseline serves outside any experiment. */
@EvalsTest
class ExperimentsHardeningTest {

    @Autowired
    Experiments experiments;

    @Autowired
    VersionRouter router;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ShopSeeder seeder;

    @Test
    void startingAnExperimentStopsThePreviousOneAndTheDatabaseAllowsOnlyOneActive() {
        Experiments.Experiment first = experiments.start("v1-baseline", "v2-payment-result", 10, null);
        Experiments.Experiment second = experiments.start("v1-baseline", "v3-eager", 20, "v2-payment-result");
        assertThat(experiments.get(first.experimentId()).orElseThrow().active()).isFalse();
        assertThat(experiments.active().orElseThrow().experimentId()).isEqualTo(second.experimentId());
        assertThat(experiments.active().orElseThrow().shadow().name()).isEqualTo("v2-payment-result");

        assertThatThrownBy(() -> jdbc.sql("""
                        insert into experiments (experiment_id, baseline, candidate, candidate_pct)
                        values ('exp-dup', '{}', '{}', 5)""").update())
                .isInstanceOf(DuplicateKeyException.class);
        assertThatThrownBy(() -> experiments.start("v1-baseline", "v9-missing", 10, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(experiments.active().orElseThrow().experimentId()).isEqualTo(second.experimentId());

        jdbc.sql("update experiments set active = false").update(); // no experiment: the default version
        seeder.seed();
        VersionRouter.Route route = router.route("c-ada");
        assertThat(route.experimentId()).isNull();
        assertThat(route.version().name()).isEqualTo("v1-baseline");
        assertThat(route.shadow()).isNull();
    }
}
