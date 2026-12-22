package com.agenticsystemdesign.goalmonitoring.supervise;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.goalmonitoring.monitor.Intervention;
import java.util.Locale;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Labels go into the report and the trace, so they must not depend on the machine's language. */
class LabelLocaleTest {

    private final Locale before = Locale.getDefault();

    @AfterEach
    void restore() {
        Locale.setDefault(before);
    }

    @Test
    void labelsAreTheSameUnderATurkishLocale() {
        Locale.setDefault(Locale.of("tr", "TR"));

        assertThat(new Outcome.Claimed("done", null).label()).isEqualTo("CLAIMED");
        assertThat(new Intervention.RefuseClaim().label()).isEqualTo("REFUSE_CLAIM");
    }
}
