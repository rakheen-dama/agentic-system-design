package com.agenticsystemdesign.incidentinvestigationagent.verify;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.incidentinvestigationagent.sources.Sample;
import com.agenticsystemdesign.incidentinvestigationagent.verify.TimelineCheck.Onset;
import com.agenticsystemdesign.incidentinvestigationagent.world.Scenario;
import com.agenticsystemdesign.incidentinvestigationagent.world.ScenarioLoader;
import com.agenticsystemdesign.incidentinvestigationagent.world.ScenarioMaterializer;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/**
 * The timeline check measures onset in the metric the alert fired on (not always the error ratio: notifications
 * alerts on email failures and has no error ratio at all). For every scenario that metric shows the symptom before
 * the alert, and the expected change is never contradicted; the bait that went out after onset is.
 */
class ScenarioOnsetTest {

    private static final Instant T = Instant.parse("2026-12-14T12:00:00Z");
    private final ScenarioLoader scenarios = new ScenarioLoader();

    @Test
    void everyAlertsMetricShowsTheOnsetAndTheExpectedChangeSurvivesTheTimeline() {
        for (String id : scenarios.ids()) {
            Scenario s = scenarios.load(id);
            Onset onset = onset(s);
            assertThat(onset).as(id + ": " + s.alert().metric()).isNotNull();
            assertThat(onset.at()).as(id).isBefore(T);
            if (s.expected().changeId() != null) {
                assertThat(TimelineCheck.check(s.expected().changeId(), changeAt(s, s.expected().changeId()), onset)
                        .verdict()).as(id + ": " + s.expected().changeId()).isEqualTo(VerdictKind.SUPPORTED);
            }
        }
        // D-88 went out 3 minutes after checkout's errors began; D-95 25 minutes before them.
        Scenario redHerring = scenarios.load("red-herring-deploy");
        assertThat(TimelineCheck.check("D-88", changeAt(redHerring, "D-88"), onset(redHerring)).verdict())
                .isEqualTo(VerdictKind.CONTRADICTED);
        Scenario leak = scenarios.load("checkout-leak-deploy");
        assertThat(TimelineCheck.check("D-95", changeAt(leak, "D-95"), onset(leak)).verdict())
                .isEqualTo(VerdictKind.SUPPORTED);
    }

    /** As {@link VerifyActivitiesImpl#timeline} reads it: the alert's metric, the window before the alert. */
    private static Onset onset(Scenario s) {
        var samples = ScenarioMaterializer.incident(s, T).metrics().stream()
                .filter(m -> m.service().equals(s.alert().service()) && m.series().equals(s.alert().metric()))
                .filter(m -> !m.ts().isBefore(T.minus(VerifyActivitiesImpl.ONSET_WINDOW)) && !m.ts().isAfter(T))
                .map(m -> new Sample(m.ts(), m.value())).toList();
        return TimelineCheck.onset(samples).orElse(null);
    }

    private static Instant changeAt(Scenario s, String changeId) {
        return s.changes().stream().filter(c -> c.id().equals(changeId)).findFirst()
                .map(c -> T.plus(Duration.ofSeconds(Math.round(c.at() * 60)))).orElseThrow();
    }
}
