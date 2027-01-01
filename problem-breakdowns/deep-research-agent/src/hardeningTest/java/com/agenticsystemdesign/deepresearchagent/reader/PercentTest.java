package com.agenticsystemdesign.deepresearchagent.reader;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.deepresearchagent.Recorded;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** A percentage is read only if its sentence can't be misunderstood. */
class PercentTest {

    private static final JsonNode SENTENCES = Recorded.read("/percentages.json");

    @Test
    void everySentenceIsReadAsAPersonWouldReadItOrLeftOpen() {
        assertThat(wrong("asWanted")).isEmpty();
        assertThat(SENTENCES.path("asWanted")).hasSize(103);
    }

    @Test
    void aNotOfAnyKindBeforeTheNumberLeavesItOpen() {
        String question = "By how many percent does it use less?";
        for (String not : List.of("They didn't save 72 percent.", "They didn’t save 72 percent.", "We save not 72 percent.",
                "No town saved 72 percent.")) {
            assertThat(Percent.read(question, not)).as(not).isEqualTo(Percent.OPEN);
        }
        assertThat(Percent.read(question, "They did save seventy-two percent.")).isEqualTo("72");
    }

    /** No list of words catches these. The README says so. */
    @Test
    void threeSentencesAreTakenWronglyAndTwoPlainOnesAreLeftOpenAndThatIsKnown() {
        assertThat(wrong("takenWrongly")).isEmpty();
        assertThat(wrong("leftOpenThoughPlain")).isEmpty();
        assertThat(SENTENCES.path("takenWrongly").size() + SENTENCES.path("leftOpenThoughPlain").size()).isEqualTo(5);
    }

    private static List<String> wrong(String group) {
        return SENTENCES.path(group).valueStream()
                .filter(one -> !Percent.read(one.get(0).asString(), one.get(1).asString()).equals(one.get(2).asString()))
                .map(one -> one + " but got " + Percent.read(one.get(0).asString(), one.get(1).asString())).toList();
    }
}
