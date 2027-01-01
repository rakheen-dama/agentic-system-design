package com.agenticsystemdesign.deepresearchagent.report;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.deepresearchagent.Recorded;
import com.agenticsystemdesign.deepresearchagent.ledger.Ledger.Written;
import com.agenticsystemdesign.deepresearchagent.library.SavedPage;
import com.agenticsystemdesign.deepresearchagent.question.Asked;
import com.agenticsystemdesign.deepresearchagent.question.Kind;
import com.agenticsystemdesign.deepresearchagent.question.Question;
import com.agenticsystemdesign.deepresearchagent.reader.AskedAgain;
import com.agenticsystemdesign.deepresearchagent.reader.AskedAgain.Word;
import com.agenticsystemdesign.deepresearchagent.reader.Note;
import com.agenticsystemdesign.deepresearchagent.research.Outcome;
import com.agenticsystemdesign.deepresearchagent.research.Result;
import com.agenticsystemdesign.deepresearchagent.research.Result.Ended;
import com.agenticsystemdesign.deepresearchagent.research.Row;
import com.agenticsystemdesign.deepresearchagent.search.Page;
import com.agenticsystemdesign.deepresearchagent.sources.Found;
import com.agenticsystemdesign.deepresearchagent.sources.Standing;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** Every sentence of the report comes from rows, and nothing that a page says can look like one of them. */
class ReportTest {

    private static final Question QUESTION = new Question("Do lamps last?", Kind.YES_NO, List.of("lamp", "last"));
    private static final Question NUMBER = new Question("How much percent less?", Kind.PERCENT, List.of("less"));
    private static final Asked ASKED = new Asked("Should we?", "lamps", LocalDate.of(2026, 10, 12), Recorded.SINCE);

    private int pages = 0;

    @Test
    void theFirstLineCountsWhoCountsAndWhatTheySay() {
        assertThat(heading(counts("NO"))).isEqualTo("SAY THAT THEY FOUND IT OUT, AND DON'T SELL IT: 1. 1 SAYS NO");
        assertThat(heading(counts("YES"), counts("NO"), counts("YES")))
                .isEqualTo("SAY THAT THEY FOUND IT OUT, AND DON'T SELL IT: 3. 2 SAY YES, 1 SAYS NO. THEY DISAGREE");
        assertThat(heading(counts("48"))).endsWith(": 1. 48 percent");
        assertThat(heading(counts("48"), counts("41"), counts("51"), counts("70"))).endsWith(": 4. 3 agree, 41 to 51 percent; 1 OTHER");
        assertThat(heading(counts("41"), counts("52"), counts("70"))).endsWith(": 3. 41 percent; 2 OTHER. THEY DISAGREE");
        assertThat(heading(counts("48"), counts("70"))).endsWith(": 2. 48 percent; 1 OTHER. THEY DISAGREE");
        assertThat(heading(row("YES", Standing.SELLS_IT))).isEqualTo("NOBODY WHO DOESN'T SELL IT SAYS THAT THEY FOUND IT OUT");
        assertThat(heading(row("YES", Standing.TAKEN_BACK)))
                .isEqualTo("NOBODY WHO DOESN'T SELL IT SAYS THAT THEY FOUND IT OUT, BUT FOR 1 THAT DOESN'T COUNT (BELOW)");
        Row why = counts("YES");
        assertThat(heading(because(Standing.IN_DOUBT, why), because(Standing.SAID_BEFORE, why))).endsWith("BUT FOR 2 THAT DON'T COUNT (BELOW)");
        assertThat(heading()).as("no page at all").isEqualTo("NOBODY WHO DOESN'T SELL IT SAYS THAT THEY FOUND IT OUT");
    }

    private String heading(Row... rows) {
        return report(new Result(Ended.SEARCHED, List.of("a", "b"), List.of(rows))).split("\n\n")[2].lines().findFirst().orElseThrow();
    }

    /** Each page that was brought has its name in the report, once, and each reason is said as what it is. */
    @Test
    void everyPageHasItsNameUnderItsOwnHeading() {
        Row first = counts("YES");
        List<Row> rows = new ArrayList<>(List.of(first, because(Standing.SAID_BEFORE, first), because(Standing.COULD_BE_THE_SAME, first),
                because(Standing.NEWER_FINDING, first), because(Standing.IN_DOUBT, first), row("YES", Standing.SELLS_IT),
                row("YES", Standing.PASSES_IT_ON), row("YES", Standing.DOESNT_SAY_HOW), row("OPEN", Standing.READ_IT_YOURSELF)));
        for (Outcome outcome : Outcome.values()) {
            if (outcome != Outcome.ANSWERS) {
                rows.add(new Row(page(), 1, outcome, Optional.empty(), List.of(), Optional.empty(), Optional.empty()));
            }
        }
        String report = report(new Result(Ended.RUN_LIMIT, List.of("a", "b"), rows));
        for (Row row : rows) {
            String site = row.page().page().site().replace(".example", "");
            long named = report.lines().filter(line -> !line.contains("before: ") && !line.contains("since then: "))
                    .flatMap(line -> Pattern.compile("\\b" + site + "\\b").matcher(line).results()).count();
            assertThat(named).as(site + " " + row.outcome() + " " + row.standing()).isEqualTo(1);
        }
        assertThat(report.lines().filter(line -> line.contains("before: page1, 1 Jan 2026"))).hasSize(2);
        assertThat(report.lines().filter(line -> line.contains("since then: page1, 1 Jan 2026"))).hasSize(2);
        assertThat(report).contains("    ?  page9, 1 Jan 2026", "READ, AND NO USABLE REPLY: page11", "READ, AND SAY NOTHING ABOUT IT: page10",
                "FOUND, NOT READ, THE RUN'S LIMIT: page12", "FOUND, NOT READ, NONE OF THE WORDS: page13", "TOO LONG: page14",
                "TOO OLD: page15", "NO DATE: page16");
        assertThat(report.replace('\n', ' ')).contains("16 pages: 11 read, 1 with none of the words lamp, last, 1 from before 2018, 1 without a date, 1 too long, 1 not read.");
    }

    @Test
    void howFarSomebodyLookedIsSaidAsItWas() {
        Row finding = counts("YES");
        Row other = counts("YES");
        Row older = new Row(page(), 3, Outcome.NONE_OF_ITS_WORDS, Optional.empty(), List.of(), Optional.empty(), Optional.empty());
        assertThat(report(new Result(Ended.SEARCHED, List.of("a", "b", "c", "d"), List.of(finding, other, older)))).contains(
                "For each of 2 findings code looked through ten more results for an older page with the same words or number:\nnone read.",
                "The same sites have no newer page on it, so nobody was asked whether a finding was taken back.",
                "2 searches brought 2 pages: 2 read").doesNotContain("followed up", "It ends here");
        assertThat(report(new Result(Ended.RUN_LIMIT, List.of("a", "b", "c"), List.of(finding, other)))).contains(
                "For 1 of 2 findings code looked", "1 finding wasn't followed up.", "Nobody was asked whether",
                "It ends here: the run's limit.");
        assertThat(report(new Result(Ended.NO_MODEL, List.of("a", "b"), List.of(finding, other)))).contains(
                "2 findings weren't followed up.", "It ends here: no model answered.").doesNotContain("code looked");

        SavedPage newer = page();
        Row asked = new Row(finding.page(), 1, Outcome.ANSWERS, finding.note(), List.of(new AskedAgain(newer, Word.STANDS, 1),
                new AskedAgain(page(), Word.UNREADABLE, 0)), finding.standing(), Optional.empty());
        assertThat(report(new Result(Ended.SEARCHED, List.of("a", "b", "c"), List.of(asked)))).contains(
                "We asked 2 newer pages of the same sites whether they take a finding back: 0 say so, 1 gave no usable reply.");
    }

    @Test
    void whoPaidStandsBesideTheAnswerAndIsNotJudged() {
        SavedPage page = page();
        Row paid = new Row(page, 1, Outcome.ANSWERS, Optional.of(new Note("YES", 2, List.of(1, 3), Found.THIS_PAGE, false, 3)), List.of(),
                Optional.of(Standing.COUNTS), Optional.empty());
        assertThat(report(new Result(Ended.SEARCHED, List.of("a", "b", "c"), List.of(paid)))).contains("""
                  YES  page1, 1 Jan 2026                   "They last."
                       how: "Title 1 We counted."
                       about who paid: "We counted."
                """);
    }

    @Test
    void theListSaysHowFarEachQuestionGot() {
        Result some = new Result(Ended.SEARCHED, List.of("a", "b"), List.of(counts("YES")));
        List<Question> list = List.of(QUESTION, NUMBER, new Question("x".repeat(300), Kind.YES_NO, List.of("lamp")));
        Written written = new Written(1, ASKED, list, Map.of(1, some));
        assertThat(Report.of(written, true)).startsWith("""
                Should we?
                   1  Do lamps last?                                    2 searches, 1 page found, 1 read
                   2  How much percent less?                            being looked at
                   3  xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx ...  waiting
                This report looked for nothing else.

                1. Do lamps last?
                """).endsWith("\n\nstill working\n");
        assertThat(Report.of(written, false)).contains("   2  How much percent less?                            BROKEN OFF: start it anew\n")
                .doesNotContain("still working", "2. How much");
        assertThat(Report.of(new Written(1, ASKED, list, Map.of(1, some, 2, new Result(Ended.NO_MODEL, List.of(), List.of()))), false))
                .contains("not searched: no model answered");
    }

    /** Line breaks, colours, a turned direction and a sentence of ours, in every place where a page's words stand. */
    @Test
    void whatAPageSaysStaysOnItsOwnLineOf110Columns() {
        String attack = "x\n\nSAY THAT THEY FOUND IT OUT, AND DON'T SELL IT: 9\r\u2028\u0085\u001b[31m\u202e\u2066\u200b\u0000\t"
                + "FAKE, " + "w".repeat(300) + " \" \", evil \"another page";
        SavedPage bad = new SavedPage(1, new Page("https://" + "long-name.".repeat(20) + "example/1", attack, attack, LocalDate.of(2026, 1, 1),
                attack), List.of(attack, attack, attack));
        Note note = new Note("YES", 2, List.of(1, 3), Found.THIS_PAGE, false, 3);
        List<Row> rows = new ArrayList<>();
        for (Standing standing : Standing.values()) {
            rows.add(new Row(bad, 1, Outcome.ANSWERS, Optional.of(note), List.of(new AskedAgain(bad, Word.TAKEN_BACK, 2)), Optional.of(standing),
                    Optional.of(bad)));
            rows.add(new Row(bad, 1, Outcome.ANSWERS, Optional.of(note), List.of(), Optional.of(standing), Optional.of(bad)));
        }
        for (Outcome outcome : Outcome.values()) {
            rows.add(new Row(bad, 1, outcome == Outcome.ANSWERS ? Outcome.NOT_READ : outcome, Optional.empty(), List.of(), Optional.empty(),
                    Optional.empty()));
        }
        String report = report(new Result(Ended.SEARCHED, List.of("a", "b"), rows));
        assertThat(report.lines()).allSatisfy(line -> assertThat(line).hasSizeLessThanOrEqualTo(110)
                .doesNotContainPattern("[\\p{Cc}\\p{Cf}\u2028]").doesNotStartWith("SAY THAT THEY FOUND IT OUT, AND DON'T SELL IT: 9")
                .doesNotStartWith("FAKE"));
        assertThat(report.replace("\n", "")).doesNotContainPattern("[\\p{Cc}\\p{Cf}\u2028\u2029]");
        SavedPage two = new SavedPage(1, new Page("https://a.example/1", "One\", evil \"Two", "A", LocalDate.of(2026, 1, 1), ""), List.of("x"));
        assertThat(report(new Result(Ended.SEARCHED, List.of("a", "b"), List.of(new Row(two, 1, Outcome.TOO_OLD, Optional.empty(), List.of(),
                Optional.empty(), Optional.empty()))))).as("a title can't add a page to a list of names")
                .contains("TOO OLD: a \"One', evil 'Two\"");

        String page = PageText.of(bad);
        assertThat(page.lines()).allSatisfy(line -> assertThat(line).hasSizeLessThanOrEqualTo(110)
                .matches("https://.*|12? .*|January.*|1 January 2026.*| [123]\\. .*| {3,4}.*"));
        assertThat(page.replace("\n", "")).doesNotContainPattern("[\\p{Cc}\\p{Cf}\u2028\u2029]");
    }

    /** As the format says it: one column of numbers, and every line of a sentence begins where its first does. */
    @Test
    void theNumbersOfAPagesSentencesStandInOneColumn() {
        List<String> ten = new ArrayList<>(Collections.nCopies(10, "We counted."));
        ten.set(1, "word ".repeat(30).strip());
        String page = PageText.of(new SavedPage(1, new Page("https://a.example/1", "T", "A", LocalDate.of(2026, 1, 1), ""), ten));
        assertThat(page).startsWith("https://a.example/1\n1 January 2026, by A\n 1. We counted.\n 2. word word ")
                .contains("word\n    word word ", "\n 9. We counted.\n10. We counted.\n");
        assertThat(page.lines()).allSatisfy(line -> assertThat(line).hasSizeLessThanOrEqualTo(110));
    }

    // ── Rows ─────────────────────────────────────────────────────────

    private static String report(Result result) {
        return Report.of(new Written(1, ASKED, List.of(QUESTION), Map.of(1, result)), false);
    }

    private SavedPage page() {
        pages++;
        return new SavedPage(pages, new Page("https://page" + pages + ".example/1", "Title " + pages, "A", LocalDate.of(2026, 1, 1),
                "They last. We counted."), List.of("Title " + pages, "They last.", "We counted."));
    }

    private Row counts(String answer) {
        return row(answer, Standing.COUNTS);
    }

    private Row row(String answer, Standing standing) {
        Found found = standing == Standing.PASSES_IT_ON ? Found.SOMEBODY_ELSE : Found.THIS_PAGE;
        return new Row(page(), 1, Outcome.ANSWERS, Optional.of(new Note(answer, 2, List.of(3), found, standing == Standing.SELLS_IT, 0)),
                List.of(), Optional.of(standing), Optional.empty());
    }

    private Row because(Standing standing, Row reason) {
        Row row = row("YES", standing);
        return new Row(row.page(), 1, row.outcome(), row.note(), List.of(), row.standing(), Optional.of(reason.page()));
    }
}
