package com.agenticsystemdesign.dataanalystagent.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.agenticsystemdesign.dataanalystagent.exam.ExamQuestion.Kind;
import com.agenticsystemdesign.dataanalystagent.exam.HeldOut.Item;
import com.agenticsystemdesign.dataanalystagent.read.Split;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** The held-out set can be run once. A wrong key has to show here, and not after half of the questions are spent. */
class HeldOutTest {

    @Test
    void heldOutKeysAreWellFormed() throws Exception {
        Optional<HeldOut> blind = HeldOut.read("/held-out.yaml");
        Optional<HeldOut> fool = HeldOut.read("/fool.yaml");
        assumeTrue(blind.isPresent() || fool.isPresent(), "neither file is there yet");
        for (HeldOut heldOut : Stream.concat(blind.stream(), fool.stream()).toList()) {
            assertThat(heldOut.questions()).isNotEmpty();
            assertThat(heldOut.mistakes()).isEmpty();
        }
    }

    @Test
    void aKeyThatCannotBeRightIsNamed() {
        assertThat(mistakes(figure("takings", "Coast", null, Split.WEEK, 1, 31))).isEmpty();
        assertThat(mistakes(figure("box_office", null, "Otters!", Split.NONE, 1, 1))).isEmpty();

        assertThat(mistakes(figure("profit", null, null, Split.NONE, 1, 31))).containsExactly("h: no figure profit");
        assertThat(mistakes(figure("takings", "Atlantis", null, Split.NONE, 1, 31)))
                .containsExactly("h: no place Atlantis");
        assertThat(mistakes(figure("box_office", null, "Jaws", Split.NONE, 1, 31))).containsExactly("h: no film Jaws");
        assertThat(mistakes(figure("takings", null, "Otters!", Split.NONE, 1, 31))).hasSize(1);
        assertThat(mistakes(figure("takings", null, null, null, 1, 31))).hasSize(1);
        assertThat(mistakes(figure("takings", null, null, Split.NONE, 31, 1))).hasSize(1);

        assertThat(mistakes(item(Kind.ONE_OFF, "Popcorn?", null))).hasSize(1);
        assertThat(mistakes(item(Kind.UNCLEAR, "Popcorn?", "SELECT 1"))).hasSize(1);
        assertThat(mistakes(item(Kind.UNCLEAR, "How much did we take?", null))).as("tuned on").hasSize(1);
        assertThat(new HeldOut(List.of(item(Kind.UNCLEAR, "A?", null), item(Kind.UNCLEAR, "B?", null))).mistakes())
                .as("one id for two").hasSize(1);
    }

    private static List<String> mistakes(Item item) {
        return new HeldOut(List.of(item)).mistakes();
    }

    private static Item figure(String figure, String place, String film, Split split, int from, int to) {
        return new Item("h", Kind.FIGURE, "What?", figure, place, film, split, LocalDate.of(2026, 3, from),
                LocalDate.of(2026, 3, to), null, "");
    }

    private static Item item(Kind kind, String question, String sql) {
        return new Item("h", kind, question, null, null, null, null, null, null, sql, "");
    }
}
