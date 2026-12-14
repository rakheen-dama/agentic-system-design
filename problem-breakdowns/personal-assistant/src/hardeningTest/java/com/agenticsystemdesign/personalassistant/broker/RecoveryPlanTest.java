package com.agenticsystemdesign.personalassistant.broker;

import static com.agenticsystemdesign.personalassistant.broker.RecoveryPlan.Found.ABSENT;
import static com.agenticsystemdesign.personalassistant.broker.RecoveryPlan.Found.FOUND;
import static com.agenticsystemdesign.personalassistant.broker.RecoveryPlan.Found.UNAVAILABLE;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.personalassistant.broker.RecoveryPlan.Step;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** RecoveryPlan's decision table, edge by edge (pure: no Spring, no database). */
class RecoveryPlanTest {

    private static final Duration RETENTION = Duration.ofHours(24);
    private static final Instant SENT = Instant.parse("2026-12-14T10:00:00Z");

    @Test
    void aKeyIsTrustedOnlyWhileTheProviderStillHoldsIt() {
        var calendar = RecoveryPlan.of(ActionKind.CREATE_EVENT, RETENTION);
        assertThat(RecoveryPlan.keyStillHeld(calendar, SENT, SENT.plus(Duration.ofHours(23)))).isTrue();
        // Past the retention the provider has forgotten the key: a resend would create a second event, so read back.
        assertThat(RecoveryPlan.keyStillHeld(calendar, SENT, SENT.plus(RETENTION))).isFalse();
        assertThat(RecoveryPlan.afterReadBack(calendar, FOUND)).isEqualTo(Step.DONE);
        assertThat(RecoveryPlan.afterReadBack(calendar, ABSENT)).isEqualTo(Step.RESEND); // strong: really absent
        // Mail and forms take no key at all.
        assertThat(RecoveryPlan.keyStillHeld(RecoveryPlan.of(ActionKind.SEND_EMAIL, RETENTION), SENT, SENT)).isFalse();
        assertThat(RecoveryPlan.keyStillHeld(RecoveryPlan.of(ActionKind.WEB_FORM, RETENTION), SENT, SENT)).isFalse();
    }

    @Test
    void anAbsentReadBackMeansResendOnlyWhenTheReadBackIsStrong() {
        var mail = RecoveryPlan.of(ActionKind.SEND_EMAIL, RETENTION);
        var form = RecoveryPlan.of(ActionKind.WEB_FORM, RETENTION);
        assertThat(RecoveryPlan.afterReadBack(mail, FOUND)).isEqualTo(Step.DONE);
        assertThat(RecoveryPlan.afterReadBack(mail, ABSENT)).isEqualTo(Step.UNKNOWN); // eventual: may not show yet
        assertThat(RecoveryPlan.afterReadBack(form, ABSENT)).isEqualTo(Step.RESEND);
        assertThat(RecoveryPlan.afterReadBack(form, UNAVAILABLE)).isEqualTo(Step.UNKNOWN);
        assertThat(RecoveryPlan.afterReadBack(mail, UNAVAILABLE)).isEqualTo(Step.UNKNOWN);
    }
}
