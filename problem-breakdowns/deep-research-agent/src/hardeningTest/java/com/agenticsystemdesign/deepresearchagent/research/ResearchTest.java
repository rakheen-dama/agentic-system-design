package com.agenticsystemdesign.deepresearchagent.research;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.deepresearchagent.NotebookLedger;
import com.agenticsystemdesign.deepresearchagent.Recorded;
import com.agenticsystemdesign.deepresearchagent.Replies;
import com.agenticsystemdesign.deepresearchagent.ReplayedModel;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelException;
import com.agenticsystemdesign.deepresearchagent.gateway.ScriptedModel;
import com.agenticsystemdesign.deepresearchagent.library.Library;
import com.agenticsystemdesign.deepresearchagent.library.SavedPage;
import com.agenticsystemdesign.deepresearchagent.question.Kind;
import com.agenticsystemdesign.deepresearchagent.question.Question;
import com.agenticsystemdesign.deepresearchagent.reader.AskedAgain.Word;
import com.agenticsystemdesign.deepresearchagent.reader.AskedAgain;
import com.agenticsystemdesign.deepresearchagent.reader.Reader;
import com.agenticsystemdesign.deepresearchagent.research.Result.Ended;
import com.agenticsystemdesign.deepresearchagent.run.Run;
import com.agenticsystemdesign.deepresearchagent.search.FrozenWeb;
import com.agenticsystemdesign.deepresearchagent.search.Page;
import com.agenticsystemdesign.deepresearchagent.sources.Standing;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** How a question ends, and that each page has its place however it ends. */
class ResearchTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 31);
    private static final Question MOTHS = new Question("Do moths like lamps?", Kind.YES_NO, List.of("moth"));
    private static final Page CLUB = page("club", "2026-03-01", "Our club counts moths near lamps. We counted 733 moths.");
    private static final Page SCHOOL = page("school", "2026-04-01", "Moths near lamps, by our pupils. We counted 541 moths.");

    private final ScriptedModel model = new ScriptedModel();

    @Test
    void whenTheModelGoesAwayThePagesThatNobodyReadAreNamedAndNothingMoreIsAsked() {
        Replies replies = replies();
        model.respondWith(request -> {
            if (model.received().size() > 2) {
                throw new ModelException(ModelException.Kind.RETRYABLE, "no answer", null);
            }
            return replies.apply(request);
        });
        Research research = research(400, CLUB, SCHOOL, page("yard", "2026-04-02", "More moths near lamps, in our yard."));

        Result first = research.ask(MOTHS);
        assertThat(first.ended()).isEqualTo(Ended.NO_MODEL);
        assertThat(first.rows()).extracting(Row::outcome).containsExactly(Outcome.ANSWERS, Outcome.NOT_READ, Outcome.NOT_READ);
        assertThat(first.searches()).as("the finding wasn't followed up").hasSize(2);

        int asked = model.received().size();
        assertThat(asked).as("two answers, and three tries of one call: nobody knocks for the next page").isEqualTo(5);
        assertThat(research.ask(MOTHS)).isEqualTo(new Result(Ended.NO_MODEL, List.of(), List.of()));
        assertThat(model.received()).as("nobody knocks again").hasSize(asked);
    }

    /** Wherever the calls run out: every page has a place, and an answer has its standing. */
    @Test
    void atWhateverCallTheLimitComesEveryPageHasItsPlace() {
        Page copy = page("paper", "2026-02-01", "Hear, hear: there were 733 moths near lamps.");
        Page later = new Page("https://club.example/2", "Club", "Club", LocalDate.of(2026, 5, 1), "We counted 733 moths near lamps.");
        for (int calls = 1; calls <= 12; calls++) {
            model.reset();
            model.respondWith(replies().says(copy, "YES", 2).knows(copy, "SOMEBODY_ELSE", "[2]", "NO")
                    .takesBack(later, CLUB, "TAKEN_BACK", 2));
            Result result = research(calls, CLUB, SCHOOL, copy, later).ask(MOTHS);
            assertThat(result.rows()).as(calls + " calls").hasSize(4)
                    .allSatisfy(row -> assertThat(row.standing().isPresent()).isEqualTo(row.outcome() == Outcome.ANSWERS));
            assertThat(result.ended()).as(calls + " calls").isEqualTo(calls < 8 ? Ended.RUN_LIMIT : Ended.SEARCHED);
            result.rows().stream().filter(row -> row.page().page().equals(CLUB) && row.isAFinding()).forEach(row ->
                    assertThat(row.askedAgain()).as("its newer page is named, asked or not").extracting(AskedAgain::word)
                            .containsExactly(result.ended() == Ended.SEARCHED ? Word.TAKEN_BACK : Word.NOT_ASKED));
            assertThat(model.received()).hasSizeLessThanOrEqualTo(calls);
        }
    }

    /** The third search is the only one that brings the page that said it first. */
    @Test
    void anOlderPageThatNoSearchBroughtIsLookedForBeforeAFindingCounts() {
        Page[] others = new Page[12];
        for (int i = 0; i < others.length; i++) {
            others[i] = page("other" + (char) ('a' + i), "2026-06-01", "Do moths like lamps? Measured counted compared study.");
        }
        Page seller = page("seller", "2026-01-05", "Buy it: 733 of them came to this thing in our yard, moth and all.");
        Page finder = page("club", "2026-03-01", "Do moths like lamps? They do. We saw 733 of them come to this thing.");
        Page[] all = Arrays.copyOf(others, 14);
        all[12] = seller;
        all[13] = finder;
        model.respondWith(new Replies().says(finder, "YES", 4).knows(finder, "THIS_PAGE", "[4]", "NO")
                .says(seller, "YES", 2).knows(seller, "THIS_PAGE", "[2]", "YES"));

        Result result = research(400, all).ask(MOTHS);

        Row club = result.rows().stream().filter(row -> row.page().page().equals(finder)).findFirst().orElseThrow();
        Row shop = result.rows().stream().filter(row -> row.page().page().equals(seller)).findFirst().orElseThrow();
        assertThat(shop.search()).isEqualTo(3);
        assertThat(result.searches()).hasSize(3).last().isEqualTo("We saw 733 of them come to this thing. We saw 733 of them"
                + " come to this thing.");
        assertThat(club.standing()).hasValue(Standing.SAID_BEFORE);
        assertThat(club.because()).hasValue(shop.page());
    }

    private static final Page FINDER = page("club", "2026-03-01", "Do moths like lamps? They do. We saw 733 of them come to this thing.");

    /** It has none of the question's words, so nobody had read it: but it has the finding's number. */
    @Test
    void thePageThatSaidItFirstIsReadWithoutAnyOfTheQuestionsWordsWhicheverSearchBringsIt() {
        Page shop = page("shop", "2026-01-05", "Lamps like these. Our own trial: we saw 733 of them come to this thing.");
        model.respondWith(new Replies().says(FINDER, "YES", 4).knows(FINDER, "THIS_PAGE", "[4]", "NO")
                .says(shop, "YES", 3).knows(shop, "THIS_PAGE", "[3]", "YES"));
        for (int others : new int[] {0, 12}) { // with so many others only the third search brings it
            Page[] pages = new Page[others + 2];
            for (int i = 0; i < others; i++) {
                pages[i] = page("other" + (char) ('a' + i), "2026-06-01", "Do moths like lamps? Measured counted compared study.");
            }
            pages[others] = shop;
            pages[others + 1] = FINDER;
            Result result = research(400, pages).ask(MOTHS);
            assertThat(row(result, shop).search()).isEqualTo(others == 0 ? 1 : 3);
            assertThat(row(result, shop).standing()).hasValue(Standing.SELLS_IT);
            assertThat(row(result, FINDER).standing()).hasValue(Standing.SAID_BEFORE);
            assertThat(result.counted()).isEmpty();
            assertThat(result.rows()).extracting(Row::page).doesNotHaveDuplicates().isSortedAccordingTo(
                    Comparator.comparing(SavedPage::id));
        }
        Page other = page("lamps", "2026-01-05", "Lamps and lamps. We saw 541 of them.");
        assertThat(row(research(400, other, FINDER).ask(MOTHS), other).outcome()).as("nothing in common: it stays unread")
                .isEqualTo(Outcome.NONE_OF_ITS_WORDS);
    }

    /** The ten results are ten more: every page that was seen already ranks before the older one here. */
    @Test
    void tenMoreResultsAreTenThatNobodyHasSeen() {
        Page[] pages = new Page[13];
        for (int i = 0; i < 10; i++) {
            pages[i] = page("other" + (char) ('a' + i), "2026-06-01", "Do moths like lamps? We saw 733 of them come to this thing.");
        }
        pages[10] = FINDER;
        pages[11] = page("seller", "2026-01-05", "We sell a lot and have seen a lot, on some nights even 733.");
        pages[12] = page("old", "2017-01-05", "We saw 733 of them come to this thing.");
        model.respondWith(new Replies().says(FINDER, "YES", 4).knows(FINDER, "THIS_PAGE", "[4]", "NO"));
        Result result = research(400, pages).ask(MOTHS);
        assertThat(result.rows().stream().filter(row -> row.search() == 3).map(row -> row.page().page().site()))
                .as("and none from before the first day that is wanted").containsExactly("seller.example");
    }

    /** An older page can be a finding itself. Then somebody may have said that before, too. */
    @Test
    void anOlderPageThatIsAFindingIsFollowedUpLikeAnyOther() {
        Page school = page("school", "2026-02-01", "Lamps. We saw 733 of them come to this thing. We noted it in book 541.");
        Page shop = page("shop", "2026-01-05", "See book 541 of ours.");
        Page longOne = page("archive", "2026-01-06", "Book 541. " + "x".repeat(12_000));
        model.respondWith(new Replies().says(FINDER, "YES", 4).knows(FINDER, "THIS_PAGE", "[4]", "NO")
                .says(school, "YES", 2).knows(school, "THIS_PAGE", "[3]", "NO").says(shop, "YES", 2).knows(shop, "THIS_PAGE", "[2]", "YES"));
        Result result = research(400, FINDER, school, shop, longOne).ask(MOTHS);
        assertThat(result.searches()).as("two, and one for each finding").hasSize(4);
        assertThat(row(result, school).because()).hasValue(row(result, shop).page());
        assertThat(row(result, longOne).outcome()).as("it can't be read, and it is named").isEqualTo(Outcome.TOO_LONG);
        assertThat(result.counted()).isEmpty();
    }

    @Test
    void itsHouseIsAskedFromTheNextDayOnAndAPageThatIsThereIsNotFetchedTwice() {
        Page next = new Page("https://club.example/2", "Club", "Club", LocalDate.of(2026, 3, 2), "We counted moths near lamps.");
        Page sameDay = new Page("https://club.example/3", "Club", "Club", LocalDate.of(2026, 3, 1), "We counted moths near lamps.");
        model.respondWith(replies().takesBack(next, CLUB, "TAKEN_BACK", 2));
        Result result = research(400, CLUB, next, sameDay).ask(MOTHS);
        assertThat(row(result, CLUB).askedAgain()).singleElement().satisfies(asked -> {
            assertThat(asked.newer()).as("the same number in the ledger").isEqualTo(row(result, next).page());
            assertThat(asked.word()).isEqualTo(Word.TAKEN_BACK);
        });
    }

    /** It is never sent, so it is no reply that can't be used. */
    @Test
    void aNewerPageThatDoesNotFitIsCalledTooLong() {
        for (String body : List.of("moths near lamps. " + "7 ".repeat(40_000), "moths near lamps. " + "7 ".repeat(5_500))) {
            Page huge = new Page("https://club.example/2", "Club", "Club", LocalDate.of(2026, 5, 1), body);
            model.respondWith(replies());
            Result result = research(400, CLUB, huge).ask(MOTHS);
            assertThat(row(result, CLUB).askedAgain()).extracting(AskedAgain::word).containsExactly(Word.TOO_LONG);
            assertThat(result.ended()).isEqualTo(Ended.SEARCHED);
        }
        assertThat(model.received()).noneMatch(request -> request.purpose().equals("still"));
    }

    private static Row row(Result result, Page page) {
        return result.rows().stream().filter(row -> row.page().page().equals(page)).findFirst().orElseThrow();
    }

    @Test
    void ofTwoNewerPagesTheNewestThatSpeaksOfItDecides() {
        Page second = new Page("https://club.example/2", "Club", "Club", LocalDate.of(2026, 5, 1), "We counted moths near lamps.");
        Page third = new Page("https://club.example/3", "Club", "Club", LocalDate.of(2026, 6, 1), "We counted moths near lamps.");
        String[][] words = {{"TAKEN_BACK", "STANDS", "COUNTS"}, {"STANDS", "TAKEN_BACK", "TAKEN_BACK"},
                {"TAKEN_BACK", "ABOUT_SOMETHING_ELSE", "TAKEN_BACK"}, {"STANDS", "ABOUT_SOMETHING_ELSE", "COUNTS"}};
        for (String[] one : words) {
            model.respondWith(replies().takesBack(second, CLUB, one[0], 2).takesBack(third, CLUB, one[1], 2));
            Result result = research(400, CLUB, second, third).ask(MOTHS);
            assertThat(result.rows().stream().filter(row -> row.page().page().equals(CLUB)).findFirst().orElseThrow()
                    .standing()).as(String.join(", ", one)).hasValue(Standing.valueOf(one[2]));
        }
        model.respondWith(replies().takesBack(third, CLUB, "PERHAPS", 2));
        Row club = research(400, CLUB, third).ask(MOTHS).rows().stream().filter(row -> row.page().page().equals(CLUB))
                .findFirst().orElseThrow();
        assertThat(club.askedAgain()).extracting(asked -> asked.word()).containsExactly(Word.UNREADABLE);
        assertThat(club.standing()).as("a reply that can't be read says nothing").hasValue(Standing.COUNTS);
    }

    @Test
    void aPageThatDoesNotFitIsNamedAndTheRunGoesOn() {
        Page letters = page("long", "2026-01-01", "moth " + "x".repeat(12_000));
        Page digits = page("digits", "2026-01-02", "moth lamps " + "7 ".repeat(5_500));
        model.respondWith(replies());
        Result result = research(400, letters, digits, CLUB).ask(MOTHS);
        assertThat(result.ended()).isEqualTo(Ended.SEARCHED);
        assertThat(result.rows().stream().collect(Collectors.toMap(row -> row.page().page().site(), Row::outcome)))
                .containsEntry("long.example", Outcome.TOO_LONG).containsEntry("digits.example", Outcome.TOO_LONG)
                .containsEntry("club.example", Outcome.ANSWERS);
        assertThat(model.received()).as("neither was sent").hasSize(2);
    }

    /** Twelve thousand letters is the limit, title and all. */
    @Test
    void thePageIsNotReadForTheFirstReasonThatFits() {
        LocalDate since = Recorded.SINCE;
        assertThat(TwoSearches.unread(page("a", "2026-01-01", "moth".repeat(2_000)), MOTHS, since)).hasValue(Outcome.NONE_OF_ITS_WORDS);
        assertThat(TwoSearches.unread(page("a", "2017-12-31", "moths"), MOTHS, since)).hasValue(Outcome.TOO_OLD);
        assertThat(TwoSearches.unread(page("a", "2018-01-01", "moths"), MOTHS, since)).isEmpty();
        assertThat(TwoSearches.unread(new Page("https://a.example/1", "t", "a", null, "moths"), MOTHS, since)).hasValue(Outcome.NO_DATE);
        String text = "moth " + "x".repeat(12_000 - "a. moth ".length());
        assertThat(TwoSearches.unread(page("a", "2026-01-01", text), MOTHS, since)).isEmpty();
        assertThat(TwoSearches.unread(page("a", "2026-01-01", text + "x"), MOTHS, since)).hasValue(Outcome.TOO_LONG);
        assertThat(MOTHS.hasAWordOn(page("a", "2026-01-01", "Mothers bathe"))).as("a whole word, or with an s").isFalse();
        Question late = new Question("Do pupils come late?", Kind.YES_NO, List.of("bus", "pupil"));
        for (String there : List.of("The bus.", "Two buses.", "All pupils.")) {
            assertThat(late.hasAWordOn(page("a", "2026-01-01", there))).as(there).isTrue();
        }
    }

    private static Replies replies() {
        return new Replies().says(CLUB, "YES", 3).knows(CLUB, "THIS_PAGE", "[3]", "NO").says(SCHOOL, "YES", 3)
                .knows(SCHOOL, "THIS_PAGE", "[3]", "NO");
    }

    private Research research(int calls, Page... pages) {
        return new Research(new FrozenWeb(List.of(pages), Set.of()).on(TODAY), new Library(new NotebookLedger()),
                new Reader(ReplayedModel.gateway(model), new Run("x", 1.00, calls), "lamps"), Recorded.SINCE);
    }

    private static Page page(String site, String day, String body) {
        return new Page("https://" + site + ".example/1", site, site, LocalDate.parse(day), body);
    }
}
