package com.agenticsystemdesign.deepresearchagent.research;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.deepresearchagent.NotebookLedger;
import com.agenticsystemdesign.deepresearchagent.Recorded;
import com.agenticsystemdesign.deepresearchagent.Replies;
import com.agenticsystemdesign.deepresearchagent.ReplayedModel;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelException;
import com.agenticsystemdesign.deepresearchagent.gateway.ScriptedModel;
import com.agenticsystemdesign.deepresearchagent.library.Library;
import com.agenticsystemdesign.deepresearchagent.question.Kind;
import com.agenticsystemdesign.deepresearchagent.question.Question;
import com.agenticsystemdesign.deepresearchagent.reader.AskedAgain.Word;
import com.agenticsystemdesign.deepresearchagent.reader.Reader;
import com.agenticsystemdesign.deepresearchagent.research.Result.Ended;
import com.agenticsystemdesign.deepresearchagent.run.Run;
import com.agenticsystemdesign.deepresearchagent.search.FrozenWeb;
import com.agenticsystemdesign.deepresearchagent.search.Page;
import com.agenticsystemdesign.deepresearchagent.sources.Standing;
import java.time.LocalDate;
import java.util.Arrays;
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
        Research research = research(400, CLUB, SCHOOL);

        Result first = research.ask(MOTHS);
        assertThat(first.ended()).isEqualTo(Ended.NO_MODEL);
        assertThat(first.rows()).extracting(Row::outcome).containsExactly(Outcome.ANSWERS, Outcome.NOT_READ);
        assertThat(first.searches()).as("the finding wasn't followed up").hasSize(2);

        int asked = model.received().size();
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
