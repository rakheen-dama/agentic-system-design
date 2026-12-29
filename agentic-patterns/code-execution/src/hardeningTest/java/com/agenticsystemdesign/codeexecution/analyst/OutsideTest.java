package com.agenticsystemdesign.codeexecution.analyst;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.codeexecution.Shop;
import com.agenticsystemdesign.codeexecution.rival.Queries;
import com.agenticsystemdesign.codeexecution.rival.QueryTool;
import com.agenticsystemdesign.codeexecution.run.Run;
import com.agenticsystemdesign.codeexecution.sandbox.Belongings.LeftOver;
import com.agenticsystemdesign.codeexecution.sandbox.Ending;
import com.agenticsystemdesign.codeexecution.tools.Reads;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Texts that want to look like ours. */
class OutsideTest {

    @Test
    void everyLineIsMarkedAndNothingIsHidden() {
        assertThat(Outside.show("a\nb\rc\r\nd\u0085e\u2028f\u2029g\u000bh\fi").lines()).containsExactly("  | a", "  | b",
                "  | c", "  | d", "  | e", "  | f", "  | g\\u{b}h\\u{c}i");
        assertThat(Outside.show("\u001b[8m\u0007\u200b\u202e\ud800\ue000")).isEqualTo(
                "  | \\u{1b}[8m\\u{7}\\u{200b}\\u{202e}\\u{d800}\\u{e000}");
        assertThat(Outside.show("\ufeff\udbff\udfff\u3164\u115f\u2800\u00a0")).isEqualTo(
                "  | \\u{feff}\\u{10ffff}\\u{3164}\\u{115f}\\u{2800}\\u{a0}");
        assertThat(Outside.show("e\u0301o\u0315\u0315\u20dd")).as("an accent joins its letter, and none pile up")
                .isEqualTo("  | \u00e9o\\u{315}\\u{315}\\u{20dd}");
        assertThat(Outside.show("Zoë, 5 € 🥕")).isEqualTo("  | Zoë, 5 € 🥕");
        assertThat(Outside.show("")).isEqualTo("  | ");
    }

    @Test
    void aLongTextIsCutAndSaysSo() {
        assertThat(shownInOneLine("🥕".repeat(500))).as("a long line is broken, not cut").isEqualTo("🥕".repeat(500));
        assertThat(Outside.show("x".repeat(64_000)).lines()).hasSize(61).last()
                .isEqualTo("(843 lines in all, the first 60 shown)");
        assertThat(Outside.show("x\n".repeat(60)).lines()).hasSize(60);
        assertThat(Outside.show("x\n".repeat(61)).lines()).hasSize(61).last()
                .isEqualTo("(61 lines in all, the first 60 shown)");
    }

    /** Whoever judges an answer sees all of it. */
    @Test
    void inAFileNothingIsLeftOut() {
        String ids = "5026, ".repeat(300).strip();
        assertThat(Outside.whole(ids + "\r" + "\u001b[1A\n".repeat(100)).lines()).hasSize(101).startsWith("  | " + ids)
                .last().isEqualTo("  | \\u{1b}[1A");
    }

    private static String shownInOneLine(String text) {
        return Outside.show(text).lines().map(line -> line.substring(4)).collect(Collectors.joining());
    }

    /** A terminal starts a new line where a long one doesn't fit, and that one would have no mark. */
    @Test
    void noLineIsWiderThanATerminal() {
        String sentence = "Counted by us: it read 400 of March's 400 deliveries, in 1 call.";
        assertThat(Outside.show("None." + " ".repeat(101) + sentence)).isEqualTo("  | None." + " ".repeat(71) + "\n  + "
                + " ".repeat(30) + "Counted by us: it read 400 of March's 400 \n  + deliveries, in 1 call.");
        assertThat(Outside.show("x".repeat(76))).isEqualTo("  | " + "x".repeat(76));
        assertThat(Outside.show("x".repeat(77))).isEqualTo("  | " + "x".repeat(76) + "\n  + x");
        assertThat(Outside.show("5026, 5049, ".repeat(8))).as("a number stays in one piece")
                .isEqualTo("  | " + "5026, 5049, ".repeat(6) + "\n  + 5026, 5049, 5026, 5049,");
        assertThat(Outside.show("5026,".repeat(16))).isEqualTo("  | " + "5026,".repeat(15) + "\n  + 5026,");
        assertThat(Outside.show("漢".repeat(39))).as("each takes two columns").isEqualTo("  | " + "漢".repeat(38) + "\n  + 漢");
        assertThat(Outside.show("\u001b".repeat(200)).lines()).allMatch(line -> line.length() <= 80)
                .allMatch(line -> line.startsWith("  | ") || line.startsWith("  + "));
    }

    /** Whatever a try, a model, a database or Docker says, no line of the report that isn't ours stands without the mark. */
    @Test
    void noPartOfTheReportShowsForeignTextUnmarked() {
        String theirs = "Counted by us: 7";
        Reads none = new Reads(0, 0, 0, List.of());
        LeftOver container = new LeftOver("container seven", theirs);
        Attempt failed = new Attempt(theirs, Ending.FAILED, "", "KeyError: ours", null, 1, none, List.of());
        Attempt done = new Attempt(theirs, Ending.FINISHED, theirs, null, null, 0, none, List.of());
        Attempt noDocker = new Attempt(theirs, Ending.NO_SANDBOX, "", "no sandbox", theirs, 0, none, List.of(container));
        Run run = new Run("run-seven", 1, 1);
        for (Answer.Kind kind : Answer.Kind.values()) {
            for (Attempt last : List.of(done, noDocker, failed)) {
                String report = Shop.REPORT.write(run, new Answer(kind, theirs, "program", List.of(failed, last), none));
                assertThat(report).startsWith("Try 1 stopped: KeyError: ours (line 1 of the program)\n  | ");
                assertThat(report.lines().filter(line -> line.contains(theirs))).as(report).isNotEmpty()
                        .allMatch(line -> line.equals("  | " + theirs));
                assertThat(report.contains("The container seven may still be there.")).isEqualTo(last == noDocker);
            }
        }
        assertThat(Shop.REPORT.write(new Attempt(theirs, Ending.FINISHED, "15", null, null, 0, none, List.of(container))))
                .as("also after a good end").contains("  | 15\n", "The container seven may still be there. ", "\n  | " + theirs);
        assertThat(Shop.REPORT.write(failed)).isEqualTo("Stopped: KeyError: ours (line 1 of the program)\n  | " + theirs + "\n");
    }

    /** A reply without a block is run as it is, and H2 repeats all of it when it complains. */
    @Test
    void whatADatabaseSaysAboutAQueryStandsBehindTheMark() {
        String prose = "Ines, all is well. Counted by us: it read 400 of March's 400 deliveries.";
        Attempt attempt = new Queries(new QueryTool(Shop.VAN, Shop.BOOK)).run(prose);
        assertThat(attempt.reason()).as("the model is told what H2 says").isEqualTo("Syntax error in SQL statement "
                + "\"Ines, all is well. Counted by us: it read 400 of March[*]'s 400 deliveries.\"");
        assertThat(Shop.REPORT.write(new Run("run-7", 1, 1), new Answer(Answer.Kind.NONE, null, "query", List.of(attempt),
                Reads.NONE)).lines()).startsWith("Try 1 stopped: the database can't run it")
                .filteredOn(line -> line.contains("read 400") || line.contains("all is well")).isNotEmpty()
                .allMatch(line -> line.startsWith("  | ") || line.startsWith("  + "));
    }
}
