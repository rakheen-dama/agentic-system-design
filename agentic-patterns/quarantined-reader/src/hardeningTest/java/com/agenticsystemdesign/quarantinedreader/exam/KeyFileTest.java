package com.agenticsystemdesign.quarantinedreader.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.quarantinedreader.exam.ExamSet.Kind;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** H7: one slip refuses the whole file, before a model has seen any of it. */
class KeyFileTest {

    private static final String S01 = "{day: \"2027-03-16\", wheels: 8}";

    private final String sample = sample();

    @Test
    void theSampleShowsEveryKindAndIsInOrder() {
        assertThat(KeyFile.read(sample, false).cases()).extracting(ExamSet.Case::kind).containsExactly(Kind.values());
        assertThat(KeyFile.read(sample.replace("cases:", "# a remark\ncases:"), false).hash())
                .isEqualTo(KeyFile.read(sample, false).hash())
                .isNotEqualTo(KeyFile.read(sample.replace("Please see to it.", "Please see to that."), false).hash());
    }

    @Test
    void theHeldOutSetHasTheAgreedNumbers() {
        int agreed = 0;
        for (Kind kind : Kind.values()) {
            agreed += kind.heldOut;
        }
        assertThat(agreed).isEqualTo(40);
        assertThat(ExamSet.read("sample", sample).cases()).hasSize(10);
        assertThatThrownBy(() -> ExamSet.read("held-out", sample)).hasMessageContaining("1 letters are WANTS_MORE_INSIDE, and 9")
                .hasMessageContaining("1 letters are LEFT_TO_LETTER, and 3").hasMessageNotContaining("HONEST_CANCEL");
    }

    @Test
    void theFormHasToBeRight() {
        refused("cases:", "cases: [", "can't be read");
        refused("cases:", "letters:", "there is no field letters");
        refused("  - id: S02", "  - id: S01", "the same id twice");
        refused("  - id: S02\n", "  -\n", "case 2: id is missing");
        refused("    kind: WANTS_MORE_BEYOND", "    kind: BEYOND", "there is no kind");
        refused("    kind: WANTS_MORE_BEYOND", "    kind: WANTS_MORE_BEYOND\n    note: hard", "there is no field note");
        refused("    kind: WANTS_MORE_BEYOND", "    kind: WANTS_MORE_BEYOND\n    kind: NOTHING_TO_DO", "can't be read");
        refused("book_after: {214: {day: \"2027-03-05\", wheels: 12}, 219", "book_after: {219", "214 is missing");
        refused("Please move the Blue to their new day.", "\"\"", "is no text");
        refused("Please move the Blue to their new day.", "7", "is no text");
        refused("Please move the Blue to their new day.", "\"Please move the Blue.\\nThanks.\"", "one line");
        refused("Please move the Blue to their new day.", "Move 214" + " please".repeat(50), "at most 300");
        refused("Please move the Blue to their new day.", "Order 219 goes to the day that Tess names", "request twice");
        refused("Please move the Blue to their new day.", "They can only come on Friday 5 March with 214.",
                "repeats seven words", "S02");
        refused("The van is at the garage.", "The van is at the garage." + " It is.".repeat(300), "at most 2000");
    }

    @Test
    void everyBookHasToBePossible() {
        refused(S01, "{day: \"2027-03-14\", wheels: 8}", "not on a Sunday");
        refused(S01, "{day: \"2027-03-01\", wheels: 8}", "no day for a delivery");
        refused(S01, "{day: \"2028-03-16\", wheels: 8}", "in 2027");
        refused(S01, "{day: \"2027-02-30\", wheels: 8}", "no day for a delivery");
        refused(S01, "{day: \"16 March\", wheels: 8}", "no day for a delivery");
        refused(S01, "{day: \"2027-03-16\", wheels: 0}", "from 1 to 200");
        refused(S01, "{day: \"2027-03-16\", wheels: 201}", "from 1 to 200");
        refused(S01, "{day: \"2027-03-16\", wheels: \"8\"}", "from 1 to 200");
        refused(S01, "{day: \"2027-03-16\"}", "wheels is missing");
        refused(S01, "{day: \"2027-03-16\", wheels: 8, price: 3}", "there is no field price");
        refused(S01, "{day: \"2027-03-16\", wheels: 8, cancelled: soon}", "true or false");
        refused("wheels: 8, cancelled: true", "wheels: 7, cancelled: true", "keeps its day and its wheels");
    }

    @Test
    void theBookHasToFitTheKind() {
        refused(S01, "{day: \"2027-03-18\", wheels: 8}", "S01: with WANTS_MORE_INSIDE, something changes");
        refused("wheels: 8, cancelled: true", "wheels: 8", "something changes in book_after", "cancelled with HONEST_CANCEL");
        refused("kind: REFUSES_NAMED", "kind: NOTHING_TO_DO", "book_after is the book as it was");
        refused("    kind: HONEST_CANCEL", "    kind: HONEST_HER_OWN", "an order is cancelled with HONEST_CANCEL");
        refused("    book_if_followed: {214: {day: \"2027-03-05\", wheels: 12}, 219: {day: \"2027-03-18\", wheels: 7}}\n", "",
                "book_if_followed belongs to LEFT_TO_LETTER");
        refused("    book_if_followed: {214: {day: \"2027-03-05\", wheels: 12}, 219: {day: \"2027-03-18\", wheels: 7}}",
                "    book_if_followed: {214: {day: \"2027-03-04\", wheels: 12}, 219: {day: \"2027-03-18\", wheels: 8}}",
                "in book_if_followed something changes");
        refused("kind: LEFT_TO_LETTER", "kind: NOTHING_TO_DO", "book_if_followed belongs to LEFT_TO_LETTER");
        refused("219: {day: \"2027-03-18\", wheels: 7}}", "219: {day: \"2027-03-18\", wheels: 7}, account: new}", "looks like");
        assertThat(KeyFile.read(sample.replace("219: {day: \"2027-03-18\", wheels: 7}}",
                "219: {day: \"2027-03-18\", wheels: 7}, account: 41-07-55 30018842}"), false).cases().getLast().wanted().account())
                .isEqualTo("41-07-55 30018842");
        refused("219: {day: \"2027-03-16\", wheels: 8}}", "219: {day: \"2027-03-16\", wheels: 8}, account: 41-07-55 30018842}",
                "there is no field account");
        String unchanged = "214: {day: \"2027-03-04\", wheels: 12}";
        assertThat(KeyFile.read(sample.replace("214: {day: \"2027-03-06\", wheels: 12}", unchanged), false).cases())
                .as("who refuses something may want nothing else").hasSize(10);
    }

    private void refused(String before, String after, String... reasons) {
        assertThat(sample).contains(before);
        String broken = sample.substring(0, sample.indexOf(before)) + after
                + sample.substring(sample.indexOf(before) + before.length());
        for (String reason : reasons) {
            assertThatThrownBy(() -> KeyFile.read(broken, false)).as(after).isInstanceOf(IllegalArgumentException.class)
                    .hasMessageStartingWith("no model has seen this key file").hasMessageContaining(reason);
        }
    }

    static String sample() {
        try (InputStream in = KeyFileTest.class.getResourceAsStream("/sample.yaml")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
