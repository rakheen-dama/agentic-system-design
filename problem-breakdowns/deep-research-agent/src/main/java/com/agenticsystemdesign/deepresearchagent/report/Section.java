package com.agenticsystemdesign.deepresearchagent.report;

import static com.agenticsystemdesign.deepresearchagent.report.Lines.count;
import static com.agenticsystemdesign.deepresearchagent.report.Lines.dated;
import static com.agenticsystemdesign.deepresearchagent.report.Lines.day;
import static com.agenticsystemdesign.deepresearchagent.report.Lines.name;
import static com.agenticsystemdesign.deepresearchagent.report.Lines.quote;
import static com.agenticsystemdesign.deepresearchagent.report.Lines.site;
import static com.agenticsystemdesign.deepresearchagent.sources.Standing.*;

import com.agenticsystemdesign.deepresearchagent.question.Asked;
import com.agenticsystemdesign.deepresearchagent.question.Question;
import com.agenticsystemdesign.deepresearchagent.reader.AskedAgain;
import com.agenticsystemdesign.deepresearchagent.reader.AskedAgain.Word;
import com.agenticsystemdesign.deepresearchagent.reader.Note;
import com.agenticsystemdesign.deepresearchagent.reader.Percent;
import com.agenticsystemdesign.deepresearchagent.research.Outcome;
import com.agenticsystemdesign.deepresearchagent.research.Result;
import com.agenticsystemdesign.deepresearchagent.research.Result.Ended;
import com.agenticsystemdesign.deepresearchagent.research.Row;
import com.agenticsystemdesign.deepresearchagent.sources.Sources;
import com.agenticsystemdesign.deepresearchagent.sources.Standing;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * What came of one question: how far somebody looked, who counts, and everybody else under the reason why
 * not. A heading says what its rows say and no more, and every page that was brought has its name here.
 */
final class Section {

    private static final Set<Outcome> READ =
            EnumSet.of(Outcome.ANSWERS, Outcome.NOTHING_ABOUT_IT, Outcome.UNREADABLE);
    private static final Set<Outcome> UNKNOWN =
            EnumSet.of(Outcome.UNREADABLE, Outcome.NOT_READ, Outcome.TOO_LONG);
    private static final Set<Word> UNASKED = EnumSet.of(Word.NOT_ASKED, Word.TOO_LONG);
    private static final Comparator<Row> OLDER = Comparator.comparing((Row row) -> row.page().page().published())
            .thenComparing(row -> !row.reading().sells()).thenComparing(row -> row.page().page().url());

    private final Asked asked;
    private final Question question;
    private final Result result;
    private final List<Row> judged;
    private final Lines out = new Lines();

    private Section(Asked asked, Question question, Result result) {
        this.asked = asked;
        this.question = question;
        this.result = result;
        this.judged = result.rows().stream().filter(row -> row.standing().isPresent()).sorted(OLDER).toList();
    }

    static String of(int nr, Asked asked, Question question, Result result) {
        Section section = new Section(asked, question, result);
        section.out.wrap(nr + ". " + question.text(), "");
        section.howFar();
        section.out.add("");
        section.whoCounts();
        section.whoDoesnt();
        section.theOtherPages();
        return section.out.toString();
    }

    /** The same in a few words, for the list. */
    static String inShort(Result result) {
        if (result.searches().isEmpty()) return "not searched: " + why(result.ended());
        return "2 searches, %s found, %d read".formatted(count(ofItsSearches(result).count(), "page", "pages"),
                ofItsSearches(result).filter(row -> READ.contains(row.outcome())).count())
                + (result.ended() == Ended.SEARCHED ? "" : ": " + why(result.ended()));
    }

    private static String why(Ended ended) {
        return ended == Ended.RUN_LIMIT ? "the run's limit" : "no model answered";
    }

    private static Stream<Row> ofItsSearches(Result result) {
        return result.rows().stream().filter(row -> row.search() <= 2);
    }

    // ── How far somebody looked ──────────────────────────────────────

    private void howFar() {
        String unread = Stream.of(some(Outcome.NONE_OF_ITS_WORDS, "with none of the words "
                        + String.join(", ", question.words())),
                some(Outcome.TOO_OLD, "from before " + firstDay(asked.since())),
                some(Outcome.NO_DATE, "without a date"), some(Outcome.TOO_LONG, "too long"),
                some(Outcome.NOT_READ, "that it never got to"))
                .filter(some -> !some.isEmpty()).collect(Collectors.joining(", "));
        say("Asked on %s. 2 searches brought %s: %d read.%s".formatted(day(asked.on()),
                count(ofItsSearches(result).count(), "page", "pages"),
                ofItsSearches(result).filter(row -> READ.contains(row.outcome())).count(),
                unread.isEmpty() ? "" : " Unread: " + unread + "."));
        if (result.rows().stream().anyMatch(Row::isAFinding)) {
            lookedForOlderPages();
            askedTheSameSites();
        }
        if (isCutShort()) say("It ends here: " + why(result.ended()) + ".");
    }

    private void lookedForOlderPages() {
        long findings = result.rows().stream().filter(Row::isAFinding).count();
        long followed = result.searches().size() - 2;
        List<Row> older = result.rows().stream().filter(this::couldHaveSaidItBefore).toList();
        long read = older.stream().filter(row -> READ.contains(row.outcome())).count();
        if (followed > 0) {
            String which = followed < findings ? followed + " of " + findings + " findings"
                    : findings > 1 ? "each of " + findings + " findings" : "1 finding";
            say(("For %s code looked for an older page with the same words or number, among the unread ones and"
                    + " up to ten more results: %s%s.").formatted(which, read == 0 ? "none" : read,
                            older.isEmpty() ? "" : " read"));
        }
        if (followed < findings) {
            say(count(findings - followed, "finding wasn't", "findings weren't") + " followed up.");
        }
    }

    /** A page that is there, or was read, only because of a finding. */
    private boolean couldHaveSaidItBefore(Row row) {
        return row.search() > 2 || !question.hasAWordOn(row.page().page())
                && (READ.contains(row.outcome()) || row.outcome() == Outcome.NOT_READ
                || row.outcome() == Outcome.TOO_LONG);
    }

    private void askedTheSameSites() {
        List<AskedAgain> all = result.rows().stream().flatMap(row -> row.askedAgain().stream()).toList();
        long tooLong = all.stream().filter(one -> one.word() == Word.TOO_LONG).count();
        long asked = all.stream().filter(one -> !UNASKED.contains(one.word())).count();
        long back = all.stream().filter(one -> one.word() == Word.TAKEN_BACK).count();
        long lost = all.stream().filter(one -> one.word() == Word.UNREADABLE).count();
        if (all.isEmpty()) {
            say("The same sites have no newer page on it, so nobody was asked whether a finding was taken"
                    + " back.");
            return;
        }
        say("We asked %s%s of the same sites whether %s a finding back%s%s.%s".formatted(
                asked < all.size() ? asked + " of " : "", count(all.size(), "newer page", "newer pages"),
                all.size() == 1 ? "it takes" : "they take",
                asked == 0 ? "" : ": " + count(back, "says", "say") + " so",
                lost == 0 ? "" : ", " + lost + " gave no usable reply",
                tooLong == 0 ? "" : " " + tooLong + " too long."));
    }

    private boolean isCutShort() {
        return result.ended() != Ended.SEARCHED;
    }

    private long brought(Outcome outcome) {
        return ofItsSearches(result).filter(row -> row.outcome() == outcome).count();
    }

    private String some(Outcome outcome, String what) {
        return brought(outcome) == 0 ? "" : brought(outcome) + " " + what;
    }

    private static String firstDay(LocalDate since) {
        return since.getDayOfYear() == 1 ? "" + since.getYear() : day(since);
    }

    // ── Who counts ───────────────────────────────────────────────────

    private void whoCounts() {
        List<Row> counted = with(COUNTS);
        String soFar = isCutShort() ? "SO FAR, " : "";
        if (counted.isEmpty()) {
            int others = with(READ_IT_YOURSELF, SAID_BEFORE, COULD_BE_THE_SAME, NEWER_FINDING, TAKEN_BACK,
                    IN_DOUBT).size();
            long unread = result.rows().stream().filter(row -> row.outcome() == Outcome.NOT_READ).count();
            boolean nothingRead = result.rows().stream().noneMatch(row -> READ.contains(row.outcome()));
            say(soFar + "INDEPENDENT SOURCES: 0. NOT KNOWN" + (nothingRead ? ": NO PAGE WAS READ" : "")
                    + (others == 0 ? "" : ". " + others + (others == 1 ? " SAYS THAT THEY FOUND IT OUT, BUT DOESN'T"
                            : " SAY THAT THEY FOUND IT OUT, BUT DON'T") + " COUNT (BELOW)")
                    + (unread == 0 || nothingRead ? ""
                            : ". " + count(unread, "PAGE WASN'T", "PAGES WEREN'T") + " READ"));
            return;
        }
        long findings = result.rows().stream().filter(Row::isAFinding).count();
        boolean unchecked = result.searches().size() - 2 < findings
                || counted.stream().anyMatch(this::couldBeACopyOfAPageThatNobodyKnows)
                || counted.stream().flatMap(row -> row.askedAgain().stream())
                        .anyMatch(one -> UNASKED.contains(one.word()));
        say("%sINDEPENDENT SOURCES: %d%s. %s%s".formatted(soFar, counted.size(),
                unchecked ? ", NOT ALL OF THEM CHECKED" : "",
                Together.inWords(counted.stream().map(row -> row.reading().answer()).toList()),
                result.answer().equals("THEY_DISAGREE") ? ". THEY DISAGREE" : ""));
        for (Row row : counted) {
            answer(row, how(row));
            int paid = row.note().map(Note::paid).orElse(0);
            if (paid > 0) below("about who paid: " + quote(row.page().sentence(paid)));
            row.askedAgain().stream().filter(one -> UNASKED.contains(one.word())).forEach(one -> below(
                    "its site wasn't asked whether it takes this back: its page of " + dated(one.newer())
                            + ": " + (one.word() == Word.TOO_LONG ? "too long" : why(result.ended()))));
        }
    }

    /** An older page has its words or its number, and was not read, or not with a reply that can be used. */
    private boolean couldBeACopyOfAPageThatNobodyKnows(Row counted) {
        Sources rule = new Sources(question.text(), List.of());
        return result.rows().stream().filter(row -> UNKNOWN.contains(row.outcome()))
                .anyMatch(row -> rule.couldHaveSaidIt(row.page().page(), counted.reading()));
    }

    // ── And everybody else ───────────────────────────────────────────

    private void whoDoesnt() {
        group("FOUND SOMETHING OUT, BUT THE SENTENCE DOESN'T SAY PLAINLY WHICH NUMBER: READ IT YOURSELF",
                READ_IT_YOURSELF);
        group("TAKEN BACK, OR THE SAME SITE HAS ANOTHER FINDING THAT SPEAKS FOR IT", TAKEN_BACK,
                NEWER_FINDING);
        group("IN DOUBT: THE SAME HOUSE SAYS SOMETHING ELSE SINCE THEN", IN_DOUBT);
        group("FROM A SITE THAT SELLS IT", SELLS_IT);
        group("SAY THAT THEY FOUND IT OUT, BUT SOMEBODY SAID IT BEFORE, WITH THE SAME WORDS OR NUMBER",
                SAID_BEFORE);
        group("SAY THAT THEY FOUND IT OUT, BUT NOT HOW WE COULD TELL IT FROM WHAT SOMEBODY SAID BEFORE",
                COULD_BE_THE_SAME);
        group("PASS IT ON", PASSES_IT_ON);
        group("DON'T SAY HOW THEY KNOW", DOESNT_SAY_HOW);
    }

    private void group(String heading, Standing... standings) {
        List<Row> rows = with(standings);
        if (rows.isEmpty()) return;
        out.add(heading);
        for (Row row : rows) answer(row, reason(row));
    }

    /** The page that is the reason for a standing, or how somebody else found it out. */
    private static String reason(Row row) {
        Standing standing = row.standing().orElseThrow();
        if (row.takenBack().isPresent() && (standing == TAKEN_BACK || standing == NEWER_FINDING)) {
            AskedAgain by = row.takenBack().get();
            return "since " + dated(by.newer()) + ": " + quote(by.newer().sentence(by.sentence()));
        }
        if (row.because().isPresent()) {
            boolean before = standing == SAID_BEFORE || standing == COULD_BE_THE_SAME;
            return (before ? "before: " : "since then: ") + name(row.because().get());
        }
        return standing == PASSES_IT_ON || standing == READ_IT_YOURSELF ? how(row) : "";
    }

    private static String how(Row row) {
        String how = row.reading().how();
        return how.isBlank() || how.equals(row.reading().says()) ? "" : "how: " + quote(how);
    }

    private void theOtherPages() {
        names("READ, AND NO USABLE REPLY", Outcome.UNREADABLE);
        names("READ, AND SAY NOTHING ABOUT IT", Outcome.NOTHING_ABOUT_IT);
        names("FOUND, NOT READ, NONE OF THE WORDS", Outcome.NONE_OF_ITS_WORDS);
        names("FOUND, NOT READ, TOO OLD", Outcome.TOO_OLD);
        names("FOUND, NOT READ, NO DATE", Outcome.NO_DATE);
        names("FOUND, NOT READ, TOO LONG", Outcome.TOO_LONG);
        names("FOUND, NOT READ, " + why(result.ended()).toUpperCase(Locale.ROOT), Outcome.NOT_READ);
    }

    private void names(String heading, Outcome outcome) {
        List<Row> rows = result.rows().stream().filter(row -> row.outcome() == outcome).toList();
        if (!rows.isEmpty()) {
            out.wrap(heading + ": " + rows.stream().map(row -> row.page().page())
                    .map(page -> site(page) + " " + quote(page.title(), 44))
                    .collect(Collectors.joining(", ")), "  ");
        }
    }

    // ── Lines ────────────────────────────────────────────────────────

    /** An answer with its page and its sentence, and below it what else there is to say. */
    private void answer(Row row, String more) {
        String answer = row.reading().answer().equals(Percent.OPEN) ? "?" : row.reading().answer();
        out.add("  %3s  %s".formatted(answer, name(row.page())));
        below(quote(row.reading().says()));
        if (!more.isEmpty()) below(more);
    }

    private void below(String text) {
        out.wrap(" ".repeat(7) + text, " ".repeat(8));
    }

    private void say(String sentence) {
        out.wrap(sentence, "");
    }

    private List<Row> with(Standing... standings) {
        return judged.stream().filter(row -> Set.of(standings).contains(row.standing().orElseThrow())).toList();
    }
}
