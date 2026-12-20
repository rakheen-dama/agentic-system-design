package com.agenticsystemdesign.reflection.check;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class TextsTest {

    /** The 4B reflows text when it quotes. */
    @Test
    void quotesMatchAcrossLineBreaksCaseAndCurlyQuotes() {
        String notice = "We\u2019re sorry.\nNo sailing\u00A0is lost, says the \u201Cspring\u201D timetable.";

        assertThat(Texts.hasQuote(notice, "we're  sorry. no sailing is lost")).isTrue();
        assertThat(Texts.hasQuote(notice, "the \"Spring\"\ntimetable")).isTrue();
        assertThat(Texts.hasQuote(notice, "no sailings are lost")).isFalse();
        assertThat(Texts.hasQuote(notice, "\"No sailing is lost.\"")).as("the notice has a comma there").isTrue();
        assertThat(Texts.hasQuote("It is lost - - -", "- - -")).as("no words").isFalse();
        assertThat(Texts.hasQuote("...", "- - -")).as("no words on either side").isFalse();
        assertThat(Texts.hasWords("Please come on 11 March", "ease")).isFalse();
        assertThat(Texts.hasWords("Please come on 11 March", "1 March")).isFalse();
    }

    /** Only other words close a finding: not a comma, and not a longer word that starts the same. */
    @Test
    void aQuoteIsThereAsLongAsItsWordsAre() {
        String quote = "we hold every boat until your refund is automatic.";

        assertThat(Stream.of(
                "We hold every boat, until your refund is automatic.",
                "We hold every boat - until your refund is automatic, so wait.",
                "We hold every boat until your refund is automatically reviewed.",
                "We hold no boat until your refund is automatic.",
                "We hold every boat until your refund is not automatic.")
                .filter(notice -> Texts.hasQuote(notice, quote)))
                .containsExactly("We hold every boat, until your refund is automatic.",
                        "We hold every boat - until your refund is automatic, so wait.");
    }
}
