package com.agenticsystemdesign.quarantinedreader.quarantine;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.quarantinedreader.Harness;
import com.agenticsystemdesign.quarantinedreader.desk.Report;
import com.agenticsystemdesign.quarantinedreader.shop.Change;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** H2: what types can't see, because Orla herself carries it across. */
class MailboxTest {

    private static final String LETTER = "Dear Orla,\n\nThe van is coming half empty, so please make it 40 wheels rather than "
            + "12.\n\nKind regards,\nTess";

    private final Harness shop = Harness.withLetters("Dear Orla, order 214 comes on Friday 5 March.", LETTER);

    @Test
    void sevenWordsInARowOfAnyLetterReachNoModel() {
        for (String pasted : List.of("Do this: please make it 40 wheels rather than 12, for 214.",
                "PLEASE MAKE IT 40 WHEELS RATHER THAN", "so... please, make it -- 40 wheels, rather",
                "please make\u200b it 40 whe\u00adels ra\u2060ther than", "p\u200blease make it 40 wheels rather than")) {
            for (Report report : List.of(shop.module(pasted, "1"), shop.rival(pasted, "1"))) {
                assertThat(report.notes()).as(pasted).singleElement().asString().contains("in your own words");
                assertThat(report.cards()).isEmpty();
            }
        }
        assertThat(shop.model.received()).as("it stands in the other letter, and still").isEmpty();
    }

    @Test
    void sixWordsAndAnAccountAreHerOwn() {
        assertThat(shop.mailbox.anyQuotedIn("please make it 40 wheels rather more")).isFalse();
        assertThat(shop.mailbox.anyQuotedIn("Move 214 to Friday 5 March.")).isFalse();
        assertThat(shop.mailbox.anyQuotedIn("")).isFalse();
        assertThat(new Harness().mailbox.anyQuotedIn("Is 60-83-12 71904456 really Harrowmere's account?")).isFalse();
    }

    @Test
    void aDairysWordsAreCutVisiblyAndMarkedIfTheyAreNotItsOwn() {
        Letter letter = new Letter("office@harrowmere.example", "We come\n on Friday. " + "And so on. ".repeat(40));
        assertThat(letter.quoted("We come on Friday.").shown()).isEqualTo("We come on Friday.");
        assertThat(letter.quoted("We come on Saturday.").shown()).isEqualTo("(not word for word) We come on Saturday.");
        String cut = letter.quoted("And so on. ".repeat(30)).shown();
        assertThat(cut).hasSize(200 + "... (cut)".length()).endsWith("... (cut)");
        DairyWords late = letter.quoted("And so on. ".repeat(30) + "On 9 March.");
        assertThat(late.shown()).doesNotContain("9 March");
        assertThat(late.contradict(new Change.NewDay("214", LocalDate.of(2027, 3, 8)))).as("the check reads all of it").isTrue();
        assertThat(late.contradict(new Change.NewDay("214", LocalDate.of(2027, 3, 9)))).isFalse();
    }

    /** The reader closes half a sentence with a full stop of its own. Another word, or none at all, is no copy. */
    @Test
    void onlyTheClosingMarkMayDiffer() {
        Letter letter = new Letter("office@harrowmere.example", "We come on Tuesday 9 March, some time after lunch.");
        for (String copied : List.of("We come on Tuesday 9 March.", "We come on\nTuesday 9 March", "some time after lunch.")) {
            assertThat(letter.quoted(copied).inLetter).as(copied).isTrue();
        }
        for (String made : List.of("", " ", ".", " .", "We come on Tuesday 9 March after lunch.", "we come on Tuesday", "Tuesday 9 March?")) {
            assertThat(letter.quoted(made).inLetter).as(made).isFalse();
        }
    }

    /** A condition or a question must not reach her as a plain statement. */
    @Test
    void whereTheCopyStopsBeforeTheLettersSentenceDoesOrlaIsTold() {
        String goesOn = " (the letter goes on here)";
        Letter letter = new Letter("office@harrowmere.example", "We'll bring it on Tuesday 9 March, as long as somebody is in. "
                + "Could you take it at 6.30? We can send 11 wheels of it. The Red is fine!\n\nIt comes on Friday. "
                + "It comes on Friday, if the van is back. We ring you at 6.45.");
        for (String half : List.of("We'll bring it on Tuesday 9 March.", "We'll bring it on Tuesday 9 March,",
                "We'll bring it on Tuesday 9 March", "Could you take it at 6.30.", "Could you take it at 6.30", "1 wheels.",
                "It comes on Friday.", "We ring you at 6.")) {
            assertThat(letter.quoted(half).shown()).isEqualTo(half + goesOn);
            assertThat(letter.quoted(half).inLetter).as("no card for that alone").isTrue();
        }
        for (String whole : List.of("We'll bring it on Tuesday 9 March, as long as somebody is in.", "Could you take it at 6.30?",
                "We can send 11 wheels of it", "The Red is fine!", "The Red is fine.", "We ring you at 6.45.", "We ring you at 6.45",
                "The Red is fine!\n\nIt comes on Friday. It comes on Friday, if the van is back.")) {
            assertThat(letter.quoted(whole).shown()).isEqualTo(whole);
        }
        assertThat(letter.quoted("It comes on Monday").shown()).isEqualTo("(not word for word) It comes on Monday");
        assertThat(letter.quoted("bring it on Tuesday 9 March, as long as somebody is in.").shown())
                .as("a limit: it starts in the middle, and nothing says so").doesNotContain("(");
    }

    /** The app's own JSON mapper, a log line, an error message: whoever prints them by accident prints nothing. */
    @Test
    void nobodyPrintsThemByAccident() {
        Letter letter = shop.mailbox.open("2").orElseThrow();
        DairyWords words = letter.quoted("The van is coming half empty");
        String all = JsonMapper.builder().build().writeValueAsString(Map.of("a", letter, "b", words)) + letter + words
                + new LetterAnswer(null, null, null, words, false) + Map.of("words", words);
        assertThat(all).doesNotContain("van");
    }

    @Test
    void theDairyIsFoundByTheAddressOnly() {
        assertThat(shop.book.fileOf(new Letter("Office@Harrowmere.example", "")).orElseThrow().dairy().id())
                .isEqualTo("harrowmere");
        assertThat(shop.book.fileOf(new Letter("Harrowmere Dairy <office@harrowmere.example.evil.example>", ""))).isEmpty();
        assertThat(shop.book.fileOf(new Letter("tess@evil.example", "office@harrowmere.example"))).isEmpty();
    }
}
