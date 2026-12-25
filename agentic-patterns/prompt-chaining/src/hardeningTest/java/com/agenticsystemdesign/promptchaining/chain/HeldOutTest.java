package com.agenticsystemdesign.promptchaining.chain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.agenticsystemdesign.promptchaining.chain.HeldOut.Item;
import com.agenticsystemdesign.promptchaining.exhibit.Maker;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** The held-out set can be run once. A wrong key has to show here, and not after half of the objects are spent. */
class HeldOutTest {

    private static final List<Maker> MAKERS = List.of(new Maker("Jabez Harker", 1880, 1910),
            new Maker("Una Lark", 1850, 1870));

    @Test
    void everyRightAnswerInTheFileIsOneThatTheModelCanGive() throws Exception {
        Optional<HeldOut> heldOut = HeldOut.read();
        assumeTrue(heldOut.isPresent(), "held-out.yaml isn't there yet");

        assertThat(heldOut.get().objects()).isNotEmpty();
        assertThat(heldOut.get().mistakes()).isEmpty();
    }

    @Test
    void aKeyThatCannotBeRightIsNamed() {
        assertThat(mistakes(item("good", "Harker, 1893.", "Jabez Harker", 1893),
                item("nobody", "Lark sold it, 1860.", "NOT_LISTED", null))).isEmpty();

        assertThat(mistakes(item("unnamed", "J.H. on the back, 1893.", "Jabez Harker", 1893))).singleElement()
                .asString().contains("unnamed").contains("isn't one of the file's makers whom the notes mention");
        assertThat(mistakes(item("year", "Harker, 1893.", "Jabez Harker", 1894))).singleElement().asString()
                .contains("1894 isn't in the notes");
        assertThat(mistakes(item("retired", "Harker, 1920.", "Jabez Harker", 1920))).singleElement().asString()
                .contains("can't have made anything in 1920");
        assertThat(mistakes(item("undated", "Harker, 1893.", "Jabez Harker", null)))
                .containsExactly("undated: no year");
        assertThat(mistakes(item("both", "Lark, 1860.", "NOT_LISTED", 1860)))
                .containsExactly("both: NOT_LISTED, and yet a year");
        assertThat(mistakes(item("twin", "Lark, 1860.", "Una Lark", 1860),
                item("twin", "Lark, 1861.", "Una Lark", 1861)))
                .containsExactly("twin: this id is used twice");
    }

    @Test
    void theKindNobodyBelongsToTheAnswerNotListed() {
        List<String> notes = List.of("Lark, 1860.");
        for (Item mixed : List.of(new Item("mixed", "NOBODY", "Wall clock", "Oak.", notes, "Una Lark", 1860),
                new Item("mixed", "PLAIN", "Wall clock", "Oak.", notes, "NOT_LISTED", null))) {
            assertThat(mistakes(mixed)).containsExactly("mixed: NOBODY and NOT_LISTED go together");
        }
    }

    private static List<String> mistakes(Item... items) {
        return new HeldOut(MAKERS, List.of(items)).mistakes();
    }

    private static Item item(String id, String note, String maker, Integer year) {
        String kind = maker.equals("NOT_LISTED") ? "NOBODY" : "PLAIN";
        return new Item(id, kind, "Wall clock", "Oak.", List.of(note), maker, year);
    }
}
