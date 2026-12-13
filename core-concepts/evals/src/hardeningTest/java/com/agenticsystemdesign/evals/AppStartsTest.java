package com.agenticsystemdesign.evals;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.evals.agent.VersionCatalog;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The app starts on the schema, the versions load, and an admitted case can't be edited in place. */
@EvalsTest
class AppStartsTest {

    @Autowired
    VersionCatalog versions;

    @Autowired
    JdbcClient jdbc;

    @Test
    void startsWithEveryVersionAndImmutableCases() {
        assertThat(versions.all()).extracting(v -> v.name()).contains("v1-baseline", "v2-payment-result", "v3-eager");
        assertThat(versions.get("v1-baseline").id()).isNotEqualTo(versions.get("v1-topk1").id());

        jdbc.sql("""
                insert into cases (case_id, version, category, body, fixture_hash, source, drafted_by, reviewed_by,
                                   reviewed_at)
                values ('probe', 1, 'COMMON', '{"expected": {}, "fixture": {}}', 'h', 'curated', 'x', 'author', now())
                """).update();
        assertThatThrownBy(() -> jdbc.sql("update cases set note = 'edited' where case_id = 'probe'").update())
                .hasMessageContaining("immutable");
        assertThatThrownBy(() -> jdbc.sql("""
                insert into cases (case_id, version, category, body, fixture_hash, source, drafted_by, reviewed_by,
                                   reviewed_at)
                values ('probe', 2, 'COMMON', '{"expected": {}, "fixture": {}}', 'h', 'curated', 'x', '', now())
                """).update()).hasMessageContaining("check");
        jdbc.sql("alter table cases disable trigger cases_immutable").update();
        jdbc.sql("delete from cases where case_id = 'probe'").update();
        jdbc.sql("alter table cases enable trigger cases_immutable").update();
    }
}
