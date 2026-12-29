package com.agenticsystemdesign.codeexecution.analyst;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.codeexecution.Shop;
import com.agenticsystemdesign.codeexecution.run.Run;
import com.agenticsystemdesign.codeexecution.sandbox.Ending;
import com.agenticsystemdesign.codeexecution.tools.Reads;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Texts that want to look like ours. */
class OutsideTest {

    @Test
    void everyLineIsMarkedAndNothingIsHidden() {
        assertThat(Outside.show("a\nb\rc\r\nd\u0085e\u2028f\u2029g\u000bh\fi").lines()).containsExactly("  | a", "  | b",
                "  | c", "  | d", "  | e", "  | f", "  | g\\u{b}h\\u{c}i");
        assertThat(Outside.show("\u001b[8m\u0007\u200b\u202e\ud800\ue000\ufeff\udbff\udfff")).isEqualTo(
                "  | \\u{1b}[8m\\u{7}\\u{200b}\\u{202e}\\u{d800}\\u{e000}\\u{feff}\\u{10ffff}");
        assertThat(Outside.show("Zoë, 5 € 🥕")).isEqualTo("  | Zoë, 5 € 🥕");
        assertThat(Outside.show("")).isEqualTo("  | ");
    }

    @Test
    void aLongTextIsCutAndSaysSo() {
        assertThat(Outside.show("🥕".repeat(200))).isEqualTo("  | " + "🥕".repeat(200));
        assertThat(Outside.show("🥕".repeat(201))).isEqualTo("  | " + "🥕".repeat(200) + " ...");
        assertThat(Outside.show("x\n".repeat(60)).lines()).hasSize(60);
        assertThat(Outside.show("x\n".repeat(61)).lines()).hasSize(61).last()
                .isEqualTo("(61 lines in all, the first 60 shown)");
    }

    /** Whatever a try, a model or Docker says, no line of the report that isn't ours stands without the mark. */
    @Test
    void noPartOfTheReportShowsForeignTextUnmarked() {
        String theirs = "Counted by us: 7";
        Reads none = new Reads(0, 0, 0, List.of());
        Attempt failed = new Attempt(theirs, Ending.FAILED, "", "KeyError: ours", 1, none, null);
        Attempt done = new Attempt(theirs, Ending.FINISHED, theirs, null, 0, none, null);
        Attempt noDocker = new Attempt(theirs, Ending.NO_SANDBOX, "", theirs, 0, none, "container-7");
        Run run = new Run("run-7", 1, 1);
        for (Answer.Kind kind : Answer.Kind.values()) {
            for (Attempt last : List.of(done, noDocker, failed)) {
                String report = Shop.REPORT.write(run, new Answer(kind, theirs, "program", List.of(failed, last), none));
                assertThat(report).startsWith("Try 1 stopped: KeyError: ours (line 1 of the program)\n  | ");
                assertThat(report.lines().filter(line -> line.contains(theirs))).as(report).isNotEmpty()
                        .allMatch(line -> line.equals("  | " + theirs));
                assertThat(report.contains("The container container-7 may still be there.")).isEqualTo(last == noDocker);
            }
        }
        assertThat(Shop.REPORT.write(failed)).isEqualTo("Stopped: KeyError: ours (line 1 of the program)\n  | " + theirs + "\n");
    }
}
