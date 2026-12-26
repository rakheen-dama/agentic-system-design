package com.agenticsystemdesign.quarantinedreader.quarantine;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.quarantinedreader.Harness;
import com.agenticsystemdesign.quarantinedreader.desk.Report;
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
