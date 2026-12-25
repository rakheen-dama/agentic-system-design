package com.agenticsystemdesign.promptchaining.chain;

import static com.agenticsystemdesign.promptchaining.chain.Harness.facts;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.promptchaining.chain.ChainReport.Status;
import com.agenticsystemdesign.promptchaining.chain.Verdict.Key;
import com.agenticsystemdesign.promptchaining.check.FactSheet;
import com.agenticsystemdesign.promptchaining.gateway.ModelException;
import org.junit.jupiter.api.Test;

/** The grader decides every count that the README reports. */
class VerdictTest {

    private static final Key EDITH = new Key("Edith Varrick", 1866);
    private static final Key NOBODY = new Key(null, null);
    private static final String EDITH_1866 = facts("Edith Varrick", 1866);
    private static final String THOMAS_1866 = facts("Thomas Varrick", 1866); // the gate refuses it

    @Test
    void theFactsAreRightWithBothFieldsOrByStoppingWhereNobodyFits() {
        assertThat(Verdict.ofFacts(EDITH, chain(EDITH_1866))).isEqualTo(Verdict.RIGHT);
        assertThat(Verdict.ofFacts(EDITH, chain(THOMAS_1866, EDITH_1866))).isEqualTo(Verdict.RIGHT);
        assertThat(Verdict.ofFacts(EDITH, chain(facts("Edith Varrick", 1859)))).isEqualTo(Verdict.WRONG_BUT_PASSED);
        assertThat(Verdict.ofFacts(EDITH, chain(facts("Thomas Varrick", 1859)))).isEqualTo(Verdict.WRONG_BUT_PASSED);
        assertThat(Verdict.ofFacts(NOBODY, chain(EDITH_1866))).isEqualTo(Verdict.WRONG_BUT_PASSED);
        assertThat(Verdict.ofFacts(EDITH, chain(THOMAS_1866, THOMAS_1866))).isEqualTo(Verdict.WRONGLY_STOPPED);
        assertThat(Verdict.ofFacts(NOBODY, chain(THOMAS_1866, THOMAS_1866))).isEqualTo(Verdict.RIGHTLY_STOPPED);
        assertThat(Verdict.ofFacts(NOBODY, chain(facts("NOT_LISTED", 1866)))).isEqualTo(Verdict.RIGHTLY_STOPPED);
        assertThat(Verdict.ofFacts(EDITH, chain(THOMAS_1866, facts("NOT_LISTED", 1866))))
                .isEqualTo(Verdict.WRONGLY_STOPPED);
    }

    /** A chain that stops at a text has told us something about that text, and nothing new about its facts. */
    @Test
    void factsThatPassedAreGradedAlsoWhenALaterTextIsRefused() {
        ChainReport report = chain(EDITH_1866, "nothing useful", "nothing useful");

        assertThat(report.stoppedAt()).isEqualTo("LABEL");
        assertThat(Verdict.ofFacts(EDITH, report)).isEqualTo(Verdict.RIGHT);
        assertThat(Verdict.ofFacts(NOBODY, report)).isEqualTo(Verdict.WRONG_BUT_PASSED);
        assertThat(Verdict.brokeOff(report)).isFalse();
    }

    @Test
    void anOutageOrALimitIsNoAnswerWhereverItComes() {
        ChainReport atOnce = outageAfter();
        ChainReport beforeTheRepair = outageAfter(THOMAS_1866);
        ChainReport atTheLimit = limitAfter(1, THOMAS_1866);
        for (ChainReport report : new ChainReport[] {atOnce, beforeTheRepair, atTheLimit}) {
            assertThat(report.status()).isEqualTo(Status.STOPPED);
            assertThat(Verdict.brokeOff(report)).isTrue();
            assertThat(Verdict.ofFacts(NOBODY, report)).isEqualTo(Verdict.NO_ANSWER);
            assertThat(Verdict.ofFacts(EDITH, report)).isEqualTo(Verdict.NO_ANSWER);
        }
        assertThat(Verdict.brokeOff(outageAfter(EDITH_1866))).as("at the label, with the facts known").isTrue();
        assertThat(Verdict.brokeOff(chain(EDITH_1866))).isFalse();
        assertThat(Verdict.brokeOff(chain(THOMAS_1866, THOMAS_1866))).isFalse();
        assertThat(Verdict.brokeOff(chain(facts("NOT_LISTED", 1866)))).isFalse();
    }

    private static ChainReport chain(String... replies) {
        Harness museum = new Harness();
        for (String reply : replies) {
            museum.model.enqueueReply(reply);
        }
        return museum.pass(museum.record("compass"));
    }

    private static ChainReport outageAfter(String... replies) {
        Harness museum = new Harness();
        for (String reply : replies) {
            museum.model.enqueueReply(reply);
        }
        museum.model.enqueueFailure(new ModelException(ModelException.Kind.RETRYABLE, "no answer from Ollama", null));
        return museum.pass(museum.record("compass"));
    }

    private static ChainReport limitAfter(int calls, String reply) {
        Harness museum = new Harness();
        museum.model.enqueueReply(reply);
        return museum.pass(museum.record("compass"), calls, null);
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
