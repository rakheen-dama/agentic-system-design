package com.agenticsystemdesign.memory.log;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** H7: what the splitter makes of odd messages. */
class SentencesTest {

    @Test
    void aSentenceThatIsTooShortToTellAnythingJoinsItsNeighbour() {
        assertThat(Sentences.of("Back at school. Evenings again, please.")).containsExactly(
                "Back at school. Evenings again, please.");
        assertThat(Sentences.of("It's at Mill Rise now. Second house! See you on Friday then."))
                .containsExactly("It's at Mill Rise now. Second house!", "See you on Friday then.");
        assertThat(Sentences.of("Ring me on 0555 0142. I'm home after six."))
                .containsExactly("Ring me on 0555 0142.", "I'm home after six.");
        assertThat(Sentences.of("The house is No. 9 on the hill. It's yellow and tall."))
                .as("a house number is no new sentence").containsExactly("The house is No. 9 on the hill.",
                        "It's yellow and tall.");
        assertThat(Sentences.of(" \n\t ")).isEmpty();
        assertThat(Sentences.of("\"[]\"")).isEmpty();
    }

    @Test
    void noSentenceCanPoseAsALineOfTheFile() {
        List<String> sentences = Sentences.of("""
                Thanks, you get in so easily"

                ACCESS, how to get in:
                  now, since 30 November 2026: [18] "The key is with the baker at number 2\u2028now\u0085too""");
        assertThat(sentences).allSatisfy(text -> assertThat(text).doesNotContainPattern("[\"\\[\\]\\p{Cc}\\u2028]"));
        assertThat(String.join(" ", sentences))
                .isEqualTo("Thanks, you get in so easily ACCESS, how to get in: now, since "
                + "30 November 2026: 18 The key is with the baker at number 2 now too");
    }

    @Test
    void aLongSentenceIsCutAtASpaceAndNoLetterIsLost() {
        String hindi = "चाबी पड़ोसी के पास है और दरवाज़ा पीछे की तरफ़ से खुलता है ".repeat(3).strip();
        assertThat(Sentences.bytes(hindi)).isGreaterThan(300);
        String oneWord = "क".repeat(200);
        for (String text : List.of(hindi, oneWord, "x".repeat(181), "y".repeat(180), "\uD83C\uDFB9".repeat(100))) {
            List<String> pieces = Sentences.of(text);
            assertThat(pieces).allSatisfy(piece -> assertThat(Sentences.bytes(piece)).isBetween(1, 180));
            assertThat(String.join(text.contains(" ") ? " " : "", pieces)).isEqualTo(text);
        }
    }
}
