package com.agenticsystemdesign.dataanalystagent.desk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.agenticsystemdesign.dataanalystagent.read.Period;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class CalendarTest {

    private static final Period DATA = new Period(LocalDate.of(2026, 1, 2), LocalDate.of(2026, 4, 13));

    @Test
    void lastWeekIsTheOneBeforeThisWeeksMonday() {
        Calendar tuesday = new Calendar(LocalDate.of(2026, 4, 14), DATA);
        assertThat(tuesday.lastWeek()).isEqualTo(april(6, 12));
        assertThat(tuesday.lastWeekend()).isEqualTo(april(11, 12));
        assertThat(tuesday.lastMonth()).isEqualTo(new Period(LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 31)));

        assertThat(new Calendar(LocalDate.of(2026, 4, 13), DATA).lastWeek()).as("on a Monday").isEqualTo(april(6, 12));
        assertThat(new Calendar(LocalDate.of(2026, 4, 12), DATA).lastWeekend()).as("on a Sunday")
                .isEqualTo(april(4, 5));
    }

    /** It would add up to nothing, and £0.00 looks like an answer. */
    @Test
    void aPeriodCannotEndBeforeItStarts() {
        assertThatIllegalArgumentException().isThrownBy(() -> april(12, 6));
    }

    private static Period april(int from, int to) {
        return new Period(LocalDate.of(2026, 4, from), LocalDate.of(2026, 4, to));
    }
}
