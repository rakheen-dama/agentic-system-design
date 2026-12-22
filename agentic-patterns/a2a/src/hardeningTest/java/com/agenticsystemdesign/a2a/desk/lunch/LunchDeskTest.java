package com.agenticsystemdesign.a2a.desk.lunch;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** What the customer reads when the offer falls short: a hold is named only when the offer could be read. */
class LunchDeskTest {

    @Test
    void aHoldIsClaimedOnlyFromAnOfferThatCouldBeRead() {
        assertThat(LunchDesk.notMet("K", List.of("main: 0 of 6 vegan portions"), "H-3"))
                .endsWith("main: 0 of 6 vegan portions. It holds a place all the same (H-3).");
        assertThat(LunchDesk.notMet("K", List.of("its result isn't one offer"), null))
                .doesNotContain("holds a place all the same").contains("couldn't confirm whether it holds a place");
    }
}
