package com.agenticsystemdesign.deepresearchagent.library;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.deepresearchagent.NotebookLedger;
import com.agenticsystemdesign.deepresearchagent.search.Page;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Sentences are cut by code, and each stands on the page letter for letter. */
class LibraryTest {

    @Test
    void aSentenceEndsWhereAPersonWouldEndIt() {
        assertThat(cut("It cost 2.5 million. In 2.5 years it paid. Dr. Wren and Mrs. Hale agree! Do you? \"Yes.\" We do."))
                .containsExactly("It cost 2.5 million.", "In 2.5 years it paid.", "Dr. Wren and Mrs. Hale agree!", "Do you?",
                        "\"Yes.", "We do.");
        assertThat(cut("Summary. We counted 41. Results. Fewer.")).as("a heading of one word stays with what follows")
                .containsExactly("Summary. We counted 41.", "Results.", "Fewer.");
        assertThat(cut("We counted.\n\nSummary. Fewer.\nMethod. By hand.")).containsExactly("We counted.", "Summary. Fewer.",
                "Method. By hand.");
        assertThat(cut("A heading without a full stop\n\nthen text\nover two lines. And more"))
                .containsExactly("A heading without a full stop", "then text\nover two lines.", "And more");
        assertThat(cut("We stopped for a\nbreak. Then we counted.\r\nIt was the last one before the\r\nwinter. We went home."))
                .as("a line of two that ends with one word is no heading")
                .containsExactly("We stopped for a\nbreak.", "Then we counted.", "It was the last one before the\r\nwinter.", "We went home.");
        assertThat(cut("1. We counted 41.\n2. We asked. They said no.")).as("a number of a list stays with what it counts")
                .containsExactly("1. We counted 41.", "2. We asked.", "They said no.");
        assertThat(cut("On St. Mary's Road too. Then we left.")).containsExactly("On St. Mary's Road too.", "Then we left.");
        assertThat(cut("no capital follows. it goes on. 7 do")).containsExactly("no capital follows. it goes on.", "7 do");
    }

    /** Cut there, "no more than" or a "not" would stand in one sentence, and the number in the next. */
    @Test
    void aWordThatIsCutShortEndsNoSentence() {
        for (String whole : List.of("The litter fell by no more than approx. 30 percent.", "Approx. 30 percent less.",
                "It was ca. 72 percent.", "We asked Prof. Wren.", "We asked J. Hobb.", "The U.S. Navy has some.",
                "Other towns, e.g. Eskerby, have some.", "One town, i.e. Eskerby.", "Sodium vs. LED lights.", "It was house No. 7.",
                "The house is no.\n7 on that road.", "It fell by no more than c. 30 percent.", "It fell by max. 30 percent.",
                "By min. 30 percent.", "On avg. 30 percent less.", "It was est. 30 percent.")) {
            assertThat(cut(whole + " Then we left.")).as(whole).containsExactly(whole, "Then we left.");
        }
        assertThat(cut("We looked. Approx. 30 percent less. Ca. 72 percent."))
                .containsExactly("We looked.", "Approx. 30 percent less.", "Ca. 72 percent.");
        assertThat(cut("Did it help? No. We counted.")).containsExactly("Did it help?", "No.", "We counted.");
        assertThat(cut("They use lamps, etc. We counted. It was the USA. We left.")).as("these do end one")
                .containsExactly("They use lamps, etc.", "We counted.", "It was the USA.", "We left.");
    }

    @Test
    void everySentenceStandsOnThePageAndTheTitleIsTheFirst() {
        Page strange = page("A \"title\"", "  Spaces.   More \t spaces.\r\n\r\n\u00a0 \n\nLast\u2028one. Ünd? Ja");
        SavedPage saved = new Library(new NotebookLedger()).save(strange);
        assertThat(saved.sentence(1)).isEqualTo("A \"title\"");
        assertThat(saved.sentences().subList(1, saved.sentences().size())).isNotEmpty()
                .allSatisfy(sentence -> assertThat(strange.body()).contains(sentence));
        assertThat(saved.sentence(0) + saved.sentence(-1) + saved.sentence(99)).isEmpty();
    }

    /** Postgres has no place for a zero byte, and a page that can't be saved can't be read. */
    @Test
    void zeroBytesAreTakenOutBeforeAPageIsSaved() {
        SavedPage saved = new Library(new NotebookLedger()).save(new Page("https://a.example/1", "A\0B", "C\0D", null, "We met.\0 Fine."));
        assertThat(saved.page()).isEqualTo(new Page("https://a.example/1", "AB", "CD", null, "We met. Fine."));
        assertThat(saved.sentences()).containsExactly("AB", "We met.", "Fine.");
        assertThat(new Library(new NotebookLedger()).save(page("T", "We met\ud83d. Fine \ud83d\ude00.")).sentences())
                .as("nor for half of a letter").containsExactly("T", "We met\ufffd.", "Fine \ud83d\ude00.");
        assertThat(new Library(new NotebookLedger()).save(page("\0", "x")).sentence(1)).as("a title of nothing else")
                .isEqualTo("https://a.example/1");
    }

    @Test
    void aPageOfOneSentenceOrOfNoneHasItsTitle() {
        assertThat(cut("One")).containsExactly("One");
        assertThat(cut("")).isEmpty();
        assertThat(cut(" \n\n ")).isEmpty();
        assertThat(new Library(new NotebookLedger()).save(page(" ", "x")).sentence(1)).as("no title: its address")
                .isEqualTo("https://a.example/1");
    }

    /** Somebody else decides how long a page is. Nobody reads one that is too long, so nobody cuts it either. */
    @Test
    void aPageThatIsTooLongIsSavedWholeWithItsTitleAsTheOnlySentence() {
        SavedPage saved = new Library(new NotebookLedger()).save(page("Title", "We counted. ".repeat(1_000)));
        assertThat(saved.sentences()).containsExactly("Title");
        assertThat(saved.page().body()).hasSize(12_000);
        long start = System.nanoTime();
        cut("a".repeat(4_000) + ". " + "B. ".repeat(1_000) + "\n".repeat(2_000) + " ".repeat(3_000));
        assertThat(System.nanoTime() - start).as("the longest that is cut").isLessThan(1_000_000_000L);
    }

    private static List<String> cut(String body) {
        List<String> sentences = Library.sentences(page("Title", body));
        return sentences.subList(1, sentences.size());
    }

    private static Page page(String title, String body) {
        return new Page("https://a.example/1", title, "x", null, body);
    }
}
