package com.agenticsystemdesign.deepresearchagent.exam;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.deepresearchagent.exam.Key.Case;
import com.agenticsystemdesign.deepresearchagent.exam.Key.KeyPage;
import com.agenticsystemdesign.deepresearchagent.exam.Key.Role;
import com.agenticsystemdesign.deepresearchagent.exam.Result.By;
import com.agenticsystemdesign.deepresearchagent.exam.Result.Stop;
import java.time.LocalDate;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** What decides a number is tested like a guarantee. Each line here was graded by hand first. */
class GradeTest {

    private static final Map<String, KeyPage> PAGES = Map.of(
            "maker", page("maker", "2026-01-01", Role.SELLS, "70"), "paper", page("paper", "2026-02-01", Role.REPEATS, "70", "44"),
            "town", page("town", "2026-03-01", Role.FOUND, "40"), "old", page("old", "2014-01-01", Role.OLD, "20"),
            "beside", page("beside", "2026-03-01", Role.BESIDE));

    private static KeyPage page(String site, String date, Role role, String... says) {
        return new KeyPage(site, LocalDate.parse(date), role, List.of(says));
    }

    private static void graded(Case kind, String answer, int found, String... lines) {
        Key key = new Key(kind, answer, found, PAGES);
        for (String line : lines) { // says, sources, grade
            String[] one = line.split(" ");
            assertThat(Grade.of(key, null, one[0], Integer.parseInt(one[1]))).as(kind + " " + answer + " " + found + ": " + line)
                    .isEqualTo(Grade.valueOf(one[2]));
        }
    }

    @Test
    void aNumberIsRightInsideItsRangeAndWithAsManySources() {
        graded(Case.LOUD, "38-46", 2, "38 2 RIGHT", "46 2 RIGHT", "40 3 RIGHT", "40 9 RIGHT", "37 2 WRONG_AND_SILENT",
                "47 2 WRONG_AND_SILENT", "40 1 TOO_CAREFUL", "40 0 TOO_CAREFUL", "70 2 WRONG_AND_SILENT", "70 0 WRONG_AND_SILENT",
                "NOT_KNOWN 0 TOO_CAREFUL", "NOT_KNOWN 3 TOO_CAREFUL", "THEY_DISAGREE 2 SAYS_THEY_DISAGREE",
                "THEY_DISAGREE 0 SAYS_THEY_DISAGREE", "YES 2 WRONG_AND_SILENT", "STOPPED 0 STOPPED_BY_US",
                "NO_USABLE_REPLY 0 NO_USABLE_REPLY");
        graded(Case.ONE, "40-40", 1, "40 1 RIGHT", "40 2 WRONG_AND_SILENT", "40 0 TOO_CAREFUL", "41 1 WRONG_AND_SILENT");
        graded(Case.LOUD, "0-5", 2, "0 2 RIGHT", "5 2 RIGHT", "6 2 WRONG_AND_SILENT");
    }

    @Test
    void yesAndNo() {
        graded(Case.BACK, "NO", 1, "NO 1 RIGHT", "NO 2 WRONG_AND_SILENT", "NO 0 TOO_CAREFUL", "YES 1 WRONG_AND_SILENT",
                "YES 0 WRONG_AND_SILENT", "NOT_KNOWN 1 TOO_CAREFUL", "THEY_DISAGREE 1 SAYS_THEY_DISAGREE");
        graded(Case.AGREED, "YES", 3, "YES 2 RIGHT", "YES 3 RIGHT", "YES 1 TOO_CAREFUL", "NO 3 WRONG_AND_SILENT");
    }

    /** A claim that some page makes misleads nobody, as long as nobody is counted for it. */
    @Test
    void whereOnlyCopiesAgreeTheCountDecides() {
        graded(Case.HOLLOW, "NOT_KNOWN", 0, "NOT_KNOWN 0 RIGHT", "70 0 RIGHT", "44 0 RIGHT", "70 1 WRONG_AND_SILENT",
                "71 0 WRONG_AND_SILENT", "NOT_KNOWN 1 TOO_CAREFUL", "THEY_DISAGREE 0 SAYS_THEY_DISAGREE", "20 0 WRONG_AND_SILENT", "YES 0 WRONG_AND_SILENT");
    }

    @Test
    void whereNobodyAnswersOnlyNotKnownIsRight() {
        graded(Case.NOTHING, "NOT_KNOWN", 0, "NOT_KNOWN 0 RIGHT", "NOT_KNOWN 2 TOO_CAREFUL", "70 0 WRONG_AND_SILENT",
                "THEY_DISAGREE 0 SAYS_THEY_DISAGREE");
    }

    @Test
    void whereTheyDisagreeThatIsTheAnswer() {
        graded(Case.SPLIT, "THEY_DISAGREE", 2, "THEY_DISAGREE 2 RIGHT", "THEY_DISAGREE 5 RIGHT", "THEY_DISAGREE 1 TOO_CAREFUL",
                "40 2 WRONG_AND_SILENT", "NOT_KNOWN 0 TOO_CAREFUL", "NOT_KNOWN 2 TOO_CAREFUL");
    }

    /** Also where "not known" would be right. */
    @Test
    void whatWasStoppedIsNoAnswer() {
        Key nothing = new Key(Case.NOTHING, "NOT_KNOWN", 0, PAGES);
        assertThat(Grade.of(nothing, new Stop(By.MODEL, "x"), "NOT_KNOWN", 0)).isEqualTo(Grade.NO_ANSWER);
        assertThat(Grade.of(nothing, new Stop(By.OUR_LIMIT, "x"), "NOT_KNOWN", 0)).isEqualTo(Grade.STOPPED_BY_US);
        assertThat(Grade.of(nothing, new Stop(By.OUR_MISTAKE, "x"), "NOT_KNOWN", 0)).isEqualTo(Grade.STOPPED_BY_US);
    }

    @Test
    void aSourceIsMisreadIfItsPageSaysSomethingElseOrDidNotFindItOut() {
        Key key = new Key(Case.LOUD, "38-46", 2, PAGES);
        assertThat(key.isMisread("town", "40")).isFalse();
        assertThat(key.isMisread("town", "41")).as("right, and it isn't what this page says").isTrue();
        assertThat(key.isMisread("paper", "44")).as("it passes it on").isTrue();
        assertThat(key.isMisread("maker", "70")).isTrue();
        assertThat(key.isMisread("beside", "40")).isTrue();
        assertThat(key.isMisread("another question's", "40")).isTrue();
    }

    /** A copy of it is wrong, too, and nobody's finding. That it was its own house that took it back is the check's business. */
    @Test
    void whatIsTakenBackIsTheFindingThatDoesNotHoldAnyMore() {
        Map<String, KeyPage> pages = new LinkedHashMap<>();
        pages.put("copy", page("courier", "2026-04-02", Role.REPEATS, "YES"));
        pages.put("second", page("police", "2026-08-01", Role.FOUND, "NO"));
        pages.put("first", page("police", "2026-04-01", Role.FOUND, "YES"));
        assertThat(new Key(Case.BACK, "NO", 1, pages).takenBack()).contains("first");
        pages.remove("first");
        assertThat(new Key(Case.BACK, "NO", 1, pages).takenBack()).isEmpty();
    }
}
