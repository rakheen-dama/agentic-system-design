package com.agenticsystemdesign.promptchaining.chain;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.promptchaining.chain.Verdict.Key;
import com.agenticsystemdesign.promptchaining.check.FactSheet;
import org.junit.jupiter.api.Test;

/** The grader decides every count that the README reports. */
class VerdictTest {

    private static final Key EDITH = new Key("Edith Varrick", 1866);
    private static final Key NOBODY = new Key(null, null);

    @Test
    void theChainIsRightOnlyWithBothFieldsOrByStoppingWhereNobodyFits() {
        assertThat(Verdict.ofChain(EDITH, new FactSheet("Edith Varrick", 1866))).isEqualTo(Verdict.RIGHT);
        assertThat(Verdict.ofChain(EDITH, new FactSheet("Edith Varrick", 1859))).isEqualTo(Verdict.WRONG_BUT_PASSED);
        assertThat(Verdict.ofChain(EDITH, new FactSheet("Thomas Varrick", 1866))).isEqualTo(Verdict.WRONG_BUT_PASSED);
        assertThat(Verdict.ofChain(EDITH, null)).isEqualTo(Verdict.WRONGLY_STOPPED);
        assertThat(Verdict.ofChain(NOBODY, null)).isEqualTo(Verdict.RIGHTLY_STOPPED);
        assertThat(Verdict.ofChain(NOBODY, new FactSheet("Edith Varrick", 1880))).isEqualTo(Verdict.WRONG_BUT_PASSED);
    }

    @Test
    void theOnePromptIsRightWithBothFieldsOrBySayingNobody() {
        assertThat(Verdict.onePromptIsRight(EDITH, new FactSheet("Edith Varrick", 1866))).isTrue();
        assertThat(Verdict.onePromptIsRight(EDITH, new FactSheet("Edith Varrick", 1859))).isFalse();
        assertThat(Verdict.onePromptIsRight(EDITH, new FactSheet("NOT_LISTED", 1866))).isFalse();
        assertThat(Verdict.onePromptIsRight(NOBODY, new FactSheet("NOT_LISTED", 1880))).isTrue();
        assertThat(Verdict.onePromptIsRight(NOBODY, new FactSheet("Edith Varrick", 1880))).isFalse();
        assertThat(Verdict.onePromptIsRight(NOBODY, new FactSheet(null, null))).as("a broken reply").isFalse();
    }
}
