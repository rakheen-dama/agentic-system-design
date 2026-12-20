package com.agenticsystemdesign.reflection.check;

import static org.assertj.core.api.Assertions.assertThat;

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
        assertThat(Texts.hasWords("Please come on 11 March", "ease")).isFalse();
        assertThat(Texts.hasWords("Please come on 11 March", "1 March")).isFalse();
    }
}
