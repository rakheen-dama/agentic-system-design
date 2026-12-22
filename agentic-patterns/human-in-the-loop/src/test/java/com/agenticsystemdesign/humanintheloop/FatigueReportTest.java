package com.agenticsystemdesign.humanintheloop;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.humanintheloop.policy.Level;
import com.agenticsystemdesign.humanintheloop.policy.Mode;
import com.agenticsystemdesign.humanintheloop.report.FatigueReport;
import com.agenticsystemdesign.humanintheloop.report.FatigueReport.Counts;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Step 5: what each policy asks of the people at the desk, and what it lets through. */
class FatigueReportTest {

    @Test
    void theReportCountsWhatEachPolicyAsksAndWhatItLetsThrough() {
        FatigueReport report = FatigueReport.ofTheWrittenShift();

        Counts actAll = report.policies().get(0);
        assertThat(actAll.policy()).isEqualTo(Mode.ACT_ALL);
        assertThat(actAll.cards()).isZero();
        assertThat(actAll.ranUnaskedThoughNeeded()).hasSize(4);
        assertThat(actAll.cardsBeforeTheEmail()).isNull();

        Counts askAll = report.policies().get(1);
        assertThat(askAll.policy()).isEqualTo(Mode.ASK_ALL);
        assertThat(askAll.cards()).isEqualTo(23);
        assertThat(askAll.needed()).isEqualTo(4);
        assertThat(askAll.needless()).isEqualTo(19);
        assertThat(askAll.ranUnaskedThoughNeeded()).isEmpty();
        assertThat(askAll.cardsBeforeTheEmail()).isEqualTo(16);

        Counts byRisk = report.policies().get(2);
        assertThat(byRisk.policy()).isEqualTo(Mode.BY_RISK);
        assertThat(byRisk.cards()).isEqualTo(4);
        assertThat(byRisk.needed()).isEqualTo(3);
        assertThat(byRisk.needless()).isEqualTo(1);
        assertThat(byRisk.cardsBeforeTheEmail()).isEqualTo(2);
        assertThat(byRisk.levels()).isEqualTo(Map.of(Level.ACT, 9L, Level.NOTIFY, 10L, Level.ASK_DUTY, 2L,
                Level.ASK_MANAGER, 2L, Level.NEVER, 1L));
        // The pattern's own miss, by name: the policy reads facts, not meaning.
        assertThat(byRisk.ranUnaskedThoughNeeded()).singleElement().asString().startsWith("#11 Move a school party");

        assertThat(report.howToRead()).contains("It isn't evidence that the policy is good");
    }
}
