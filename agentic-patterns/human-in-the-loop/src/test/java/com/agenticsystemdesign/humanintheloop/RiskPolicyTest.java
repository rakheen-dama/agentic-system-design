package com.agenticsystemdesign.humanintheloop;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.humanintheloop.action.Order;
import com.agenticsystemdesign.humanintheloop.action.TheatreActions;
import com.agenticsystemdesign.humanintheloop.policy.Facts;
import com.agenticsystemdesign.humanintheloop.policy.Level;
import com.agenticsystemdesign.humanintheloop.policy.Mode;
import com.agenticsystemdesign.humanintheloop.policy.RiskPolicy;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Step 1 of the lesson: code decides which actions a person must own. */
class RiskPolicyTest {

    @Test
    void thePolicyAsksAboutWhatIsBigOrTouchesManyAndCannotBeUndone() {
        assertThat(refund(0, "50")).isEqualTo(Level.NOTIFY);
        assertThat(refund(0, "50.01")).isEqualTo(Level.ASK_DUTY);
        assertThat(refund(0, "150")).isEqualTo(Level.ASK_DUTY);
        assertThat(refund(0, "150.01")).isEqualTo(Level.ASK_MANAGER);
        // A big refund cut into small ones is still a big refund: £24, after £36 today.
        assertThat(refund(36_00, "24")).isEqualTo(Level.ASK_DUTY);

        assertThat(people(0, true)).isEqualTo(Level.ACT);
        assertThat(people(1, false)).isEqualTo(Level.NOTIFY);
        assertThat(people(50, true)).isEqualTo(Level.NOTIFY);
        assertThat(people(50, false)).isEqualTo(Level.ASK_DUTY);
        assertThat(people(51, true)).isEqualTo(Level.ASK_MANAGER);

        // The whole order is a manager's to give. A penny more is nobody's, and no mode lets it through.
        assertThat(refund(0, "192")).isEqualTo(Level.ASK_MANAGER);
        for (Mode mode : Mode.values()) {
            assertThat(RiskPolicy.judge(facts(0, "192.01"), mode).level()).as("%s", mode).isEqualTo(Level.NEVER);
        }
        // What isn't in the catalogue has no facts, so there is nothing to judge.
        assertThat(TheatreActions.find("delete_order")).isEmpty();
    }

    private static Level refund(long alreadyPence, String amount) {
        return RiskPolicy.judge(facts(alreadyPence, amount), Mode.BY_RISK).level();
    }

    private static Facts facts(long alreadyPence, String amount) {
        Order order = new Order("BW-3107", "Imogen Hale", 6, "GO-16A", 192_00, alreadyPence, 1);
        return TheatreActions.find("refund_order").orElseThrow().facts()
                .apply(Map.of("order_id", "BW-3107", "amount", amount), order);
    }

    private static Level people(int people, boolean reversible) {
        return RiskPolicy.judge(new Facts("any", 0, 0, reversible, people), Mode.BY_RISK).level();
    }
}
