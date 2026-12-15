package com.agenticsystemdesign.incidentinvestigationagent.world;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.incidentinvestigationagent.support.IncidentTestSupport;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * Two demo starts at the same instant (the test clock is pinned, so the same second and millisecond) get a realm and
 * an alert of their own: their telemetry never mixes, and webhook alerts go to the newer one. A start never reuses a
 * realm that already holds an incident.
 */
class NewLiveRealmTest extends IncidentTestSupport {

    @Test
    void twoStartsInTheSameInstantGetRealmsOfTheirOwn() throws Exception {
        JsonMapper json = JsonMapper.builder().build();
        String first = json.readTree(startIncident("checkout-timeout")).get("alert_id").asString();
        String firstRealm = world.currentLiveRealm();
        String second = json.readTree(startIncident("checkout-timeout")).get("alert_id").asString();
        String secondRealm = world.currentLiveRealm();

        assertThat(secondRealm).isNotEqualTo(firstRealm).matches("live-\\d{13}-[0-9a-f]{4}");
        assertThat(first).endsWith(firstRealm);
        assertThat(second).isNotEqualTo(first).endsWith(secondRealm);
        assertThat(jdbc.sql("select realm from world.incidents where realm in (:a, :b) order by id")
                .param("a", firstRealm).param("b", secondRealm).query(String.class).list())
                .isEqualTo(List.of(firstRealm, secondRealm));

        // A name already in use is refused before anything is written.
        assertThatThrownBy(() -> world.start("red-herring-deploy", now(), firstRealm, true))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("already holds an incident");
        assertThat(jdbc.sql("select count(*) from world.incidents where realm = :r").param("r", firstRealm)
                .query(Integer.class).single()).isEqualTo(1);
        assertThat(world.currentLiveRealm()).isEqualTo(secondRealm);
    }
}
