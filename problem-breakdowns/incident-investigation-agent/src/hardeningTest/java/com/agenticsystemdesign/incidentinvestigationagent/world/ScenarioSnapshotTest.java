package com.agenticsystemdesign.incidentinvestigationagent.world;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.incidentinvestigationagent.investigation.CauseKind;
import com.agenticsystemdesign.incidentinvestigationagent.support.IncidentTestSupport;
import com.agenticsystemdesign.incidentinvestigationagent.world.Scenario.ChangeSpec;
import com.agenticsystemdesign.incidentinvestigationagent.world.Scenario.CommitSpec;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Every scenario materialises, and an eval case's snapshot can't see past its cutoff: no row after it, none of the
 * post-incident fix, revert or postmortem. And each case stays fair: its expected change and its faults survive the
 * cut, and its services are in the catalog.
 */
class ScenarioSnapshotTest extends IncidentTestSupport {

    /** Each world table with a time column, and that column. */
    private static final Map<String, String> TIMED = Map.of("metric_samples", "ts", "error_events", "ts",
            "log_lines", "ts", "changes", "ts", "commits", "ts", "incidents", "alert_at");

    @Test
    void everyScenarioLoadsAndASnapshotHoldsNothingAfterItsCutoff() {
        assertThat(world.scenarios()).hasSize(10);
        for (String id : world.scenarios()) {
            Scenario s = world.scenario(id);
            String live = "h-live-" + id;
            String snap = "h-case-" + id;
            Instant alertAt = now();
            world.startIncident(id, alertAt, live);
            world.resolveIncident(live, id);
            Instant cutoff = alertAt.plus(Duration.ofMinutes(s.replay().cutoffMin()));
            world.snapshot(live, snap, cutoff);

            for (var table : TIMED.entrySet()) {
                assertThat(later(table.getKey(), table.getValue(), snap, cutoff)).as(id + ": " + table.getKey())
                        .isZero();
            }
            // The cut did something: the live realm holds the recovery and the fix after the cutoff.
            assertThat(later("metric_samples", "ts", live, cutoff)).as(id).isPositive();
            assertThat(later("commits", "ts", live, cutoff)).as(id).isPositive();

            List<String> postChanges = s.postIncident().changes().stream().map(ChangeSpec::id).toList();
            List<String> postShas = s.postIncident().commits().stream().map(CommitSpec::sha).toList();
            assertThat(postShas).as(id + ": a postmortem or fix commit").isNotEmpty();
            assertThat(strings("select change_id from world.changes where realm = :r", snap))
                    .noneMatch(postChanges::contains);
            assertThat(strings("select sha from world.commits where realm = :r", snap))
                    .noneMatch(postShas::contains);
            assertThat(strings("select sha from world.repo_files where realm = :r", snap))
                    .noneMatch(postShas::contains);

            // Fair: what a careful investigator needs is still there.
            if (!s.expected().unresolvable()) {
                assertThat(CauseKind.valueOf(s.expected().causeKind())).isNotNull();
                assertThat(jdbc.sql("select service_id from catalog_services").query(String.class).list())
                        .as(id).contains(s.alert().service(), s.expected().service());
            }
            if (s.expected().changeId() != null) {
                assertThat(strings("select change_id from world.changes where realm = :r", snap))
                        .contains(s.expected().changeId());
            }
            for (var fault : s.faults()) {
                assertThat(strings("select source from world.source_faults where realm = :r and down", snap))
                        .contains(fault.source());
            }
        }
    }

    private long later(String table, String column, String realm, Instant cutoff) {
        return jdbc.sql("select count(*) from world.%s where realm = :r and %s > :c".formatted(table, column))
                .param("r", realm).param("c", Timestamp.from(cutoff)).query(Long.class).single();
    }

    private List<String> strings(String sql, String realm) {
        return jdbc.sql(sql).param("r", realm).query(String.class).list();
    }
}
