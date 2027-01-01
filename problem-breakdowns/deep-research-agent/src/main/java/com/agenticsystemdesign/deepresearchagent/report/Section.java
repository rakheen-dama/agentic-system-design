package com.agenticsystemdesign.deepresearchagent.report;

import static com.agenticsystemdesign.deepresearchagent.report.Lines.WIDTH;
import static com.agenticsystemdesign.deepresearchagent.report.Lines.count;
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
        say("Asked on %s. 2 searches brought %s: %d read, %d with none of the words %s, %d from before %s%s%s%s."
                .formatted(day(asked.on()), count(ofItsSearches(result).count(), "page", "pages"),
                        ofItsSearches(result).filter(row -> READ.contains(row.outcome())).count(),
                        brought(Outcome.NONE_OF_ITS_WORDS), String.join(", ", question.words()),
                        brought(Outcome.TOO_OLD), firstDay(asked.since()), ifAny(Outcome.NO_DATE, "without a date"),
                        ifAny(Outcome.TOO_LONG, "too long"), ifAny(Outcome.NOT_READ, "not read")));
        long findings = ofItsSearches(result).filter(Row::isAFinding).count();
        if (findings > 0) {
            lookedForOlderPages(findings);
            askedTheSameSites();
        }
        if (result.ended() != Ended.SEARCHED) say("It ends here: " + why(result.ended()) + ".");
    }

    private void lookedForOlderPages(long findings) {
        long followed = result.searches().size() - 2;
        List<Row> older = result.rows().stream().filter(row -> row.search() > 2).toList();
        long read = older.stream().filter(row -> READ.contains(row.outcome())).count();
        if (followed > 0) {
            String which = followed < findings ? followed + " of " + findings + " findings"
                    : findings > 1 ? "each of " + findings + " findings" : "1 finding";
            say("For %s code looked through ten more results for an older page with the same words or number: %s%s."
                    .formatted(which, read == 0 ? "none" : read, older.isEmpty() ? "" : " read"));
        }
        if (followed < findings) {
            say(count(findings - followed, "finding wasn't", "findings weren't") + " followed up.");
        }
    }

    private void askedTheSameSites() {
        List<AskedAgain> all = result.rows().stream().flatMap(row -> row.askedAgain().stream()).toList();
        long back = all.stream().filter(one -> one.word() == Word.TAKEN_BACK).count();
        long lost = all.stream().filter(one -> one.word() == Word.UNREADABLE).count();
        if (!all.isEmpty()) {
            say("We asked %s of the same sites whether %s a finding back: %s so%s.".formatted(
                    count(all.size(), "newer page", "newer pages"), all.size() == 1 ? "it takes" : "they take",
                    count(back, "says", "say"), lost == 0 ? "" : ", " + lost + " gave no usable reply"));
        } else if (result.ended() == Ended.SEARCHED) {
            say("The same sites have no newer page on it, so nobody was asked whether a finding was taken back.");
        } else {
            say("Nobody was asked whether a finding was taken back.");
        }
    }

    private long brought(Outcome outcome) {
        return ofItsSearches(result).filter(row -> row.outcome() == outcome).count();
    }

    private String ifAny(Outcome outcome, String what) {
        return brought(outcome) == 0 ? "" : ", " + brought(outcome) + " " + what;
    }

    private static String firstDay(LocalDate since) {
        return since.getDayOfYear() == 1 ? "" + since.getYear() : day(since);
    }

    // ── Who counts ───────────────────────────────────────────────────

    private void whoCounts() {
        List<Row> counted = with(COUNTS);
        int others = with(READ_IT_YOURSELF, SAID_BEFORE, COULD_BE_THE_SAME, NEWER_FINDING, TAKEN_BACK,
                IN_DOUBT).size();
        if (counted.isEmpty()) {
            out.add("NOBODY WHO DOESN'T SELL IT SAYS THAT THEY FOUND IT OUT" + (others == 0 ? ""
                    : ", BUT FOR %d THAT %s COUNT (BELOW)".formatted(others, others == 1 ? "DOESN'T" : "DON'T")));
            return;
        }
        String disagree = result.answer().equals("THEY_DISAGREE") ? ". THEY DISAGREE" : "";
        out.add("SAY THAT THEY FOUND IT OUT, AND DON'T SELL IT: %d. %s%s".formatted(counted.size(),
                Together.inWords(counted.stream().map(row -> row.reading().answer()).toList()), disagree));
        for (Row row : counted) {
            answer(row, how(row));
            int paid = row.note().map(Note::paid).orElse(0);
            if (paid > 0) below("about who paid: " + quote(row.page().sentence(paid), WIDTH - 26));
        }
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
        Optional<AskedAgain> back = row.takenBack();
        if (back.isPresent()) {
            AskedAgain by = back.get();
            return "since " + name(by.newer().page()).replaceFirst("^.*, ", "") + ": "
                    + quote(by.newer().sentence(by.sentence()), WIDTH - 30);
        }
        if (row.because().isPresent()) {
            boolean before = standing == SAID_BEFORE || standing == COULD_BE_THE_SAME;
            return (before ? "before: " : "since then: ") + name(row.because().get().page());
        }
        return standing == PASSES_IT_ON || standing == READ_IT_YOURSELF ? how(row) : "";
    }

    private static String how(Row row) {
        String how = row.reading().how();
        return how.isBlank() || how.equals(row.reading().says()) ? "" : "how: " + quote(how, WIDTH - 14);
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
                    .map(page -> site(page) + " " + quote(page.title().replace('"', '\''), 44))
                    .collect(Collectors.joining(", ")), "  ");
        }
    }

    // ── Lines ────────────────────────────────────────────────────────

    /** An answer with its page, its day and its sentence, and below it what else there is to say. */
    private void answer(Row row, String more) {
        String answer = row.reading().answer().equals(Percent.OPEN) ? "?" : row.reading().answer();
        String head = "  %3s  %s".formatted(answer, name(row.page().page()));
        String sentence = quote(row.reading().says(), WIDTH - 12);
        if (Math.max(head.length(), 42) + 1 + sentence.length() <= WIDTH) {
            out.add("%-42s %s".formatted(head, sentence));
        } else {
            out.add(head);
            below(sentence);
        }
        if (!more.isEmpty()) below(more);
    }

    private void below(String text) {
        out.add(" ".repeat(7) + text);
    }

    private void say(String sentence) {
        out.wrap(sentence, "");
    }

    private List<Row> with(Standing... standings) {
        return judged.stream().filter(row -> Set.of(standings).contains(row.standing().orElseThrow())).toList();
    }
}
