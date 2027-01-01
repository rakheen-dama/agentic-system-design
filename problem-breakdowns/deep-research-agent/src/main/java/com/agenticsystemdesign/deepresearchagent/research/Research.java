package com.agenticsystemdesign.deepresearchagent.research;

import com.agenticsystemdesign.deepresearchagent.gateway.ModelException;
import com.agenticsystemdesign.deepresearchagent.gateway.UnreadableReplyException;
import com.agenticsystemdesign.deepresearchagent.library.Library;
import com.agenticsystemdesign.deepresearchagent.library.SavedPage;
import com.agenticsystemdesign.deepresearchagent.question.Question;
import com.agenticsystemdesign.deepresearchagent.reader.AskedAgain;
import com.agenticsystemdesign.deepresearchagent.reader.AskedAgain.Word;
import com.agenticsystemdesign.deepresearchagent.reader.Reader;
import com.agenticsystemdesign.deepresearchagent.research.Result.Ended;
import com.agenticsystemdesign.deepresearchagent.research.TwoSearches.Brought;
import com.agenticsystemdesign.deepresearchagent.run.LimitException;
import com.agenticsystemdesign.deepresearchagent.run.LimitException.Limit;
import com.agenticsystemdesign.deepresearchagent.search.Page;
import com.agenticsystemdesign.deepresearchagent.search.Web;
import com.agenticsystemdesign.deepresearchagent.sources.Judged;
import com.agenticsystemdesign.deepresearchagent.sources.Reading;
import com.agenticsystemdesign.deepresearchagent.sources.Sources;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The questions of one report, one after the other. Each gets its two searches, and everything that they
 * bring has a place in the result. No model is asked whether that is enough.
 */
public final class Research {

    private static final int NEWER_PAGES = 2;

    private final Web web;
    private final Library library;
    private final Reader reader;
    private final LocalDate since;
    private Ended ended = Ended.SEARCHED; // or what stopped the run: then nothing more is asked

    public Research(Web web, Library library, Reader reader, LocalDate since) {
        this.web = web;
        this.library = library;
        this.reader = reader;
        this.since = since;
    }

    public Result ask(Question question) {
        if (stopped()) return new Result(ended, List.of(), List.of());
        List<String> searches = new ArrayList<>(TwoSearches.words(question));
        List<Row> rows = new ArrayList<>();
        for (Brought brought : TwoSearches.bring(question, since, web)) rows.add(read(brought, question));

        for (Row finding : rows.stream().filter(Row::isAFinding).toList()) {
            if (stopped()) break;
            searches.add(words(finding));
            for (Page older : whoCouldHaveSaidItBefore(finding, question, rows)) {
                rows.add(read(new Brought(older, searches.size(), TwoSearches.unread(older, question, since)),
                        question));
            }
        }
        rows.replaceAll(row -> row.isAFinding() ? row.with(newerOfItsHouse(row, rows)) : row);
        return new Result(ended, searches, judged(question, rows));
    }

    /** The page is saved before any model reads it. */
    private Row read(Brought brought, Question question) {
        SavedPage page = library.save(brought.page());
        int search = brought.search();
        if (brought.unread().isPresent()) return Row.without(page, search, brought.unread().get());
        if (stopped()) return Row.without(page, search, Outcome.NOT_READ);
        try {
            return reader.read(page, question).map(note -> Row.answers(page, search, note))
                    .orElseGet(() -> Row.without(page, search, Outcome.NOTHING_ABOUT_IT));
        } catch (UnreadableReplyException e) {
            return Row.without(page, search, Outcome.UNREADABLE);
        } catch (LimitException | ModelException e) {
            return Row.without(page, search, stops(e) ? Outcome.NOT_READ : Outcome.TOO_LONG);
        }
    }

    /** One more search for each finding: older pages of other houses with the same words or number. */
    private List<Page> whoCouldHaveSaidItBefore(Row finding, Question question, List<Row> rows) {
        Set<String> seen = rows.stream().map(row -> row.page().page().url()).collect(Collectors.toSet());
        Sources rule = new Sources(question.text(), List.of());
        return web.search(words(finding), TwoSearches.RESULTS + seen.size()).stream()
                .filter(hit -> !seen.contains(hit.url())).limit(TwoSearches.RESULTS)
                .map(hit -> web.open(hit.url()))
                .filter(page -> page.published() != null && !page.published().isBefore(since))
                .filter(page -> rule.couldHaveSaidIt(page, finding.reading())).toList();
    }

    /** Papers never correct themselves. So whoever published a finding is asked: does it still stand? */
    private List<AskedAgain> newerOfItsHouse(Row finding, List<Row> rows) {
        Page page = finding.page().page();
        List<AskedAgain> asked = new ArrayList<>();
        for (Web.Hit hit : web.search(words(finding), NEWER_PAGES, page.site(), page.published())) {
            if (stopped()) break;
            SavedPage newer = rows.stream().map(Row::page).filter(one -> one.page().url().equals(hit.url()))
                    .findFirst().orElseGet(() -> library.save(web.open(hit.url())));
            try {
                asked.add(reader.stillSo(finding.reading().says(), page.published(), newer));
            } catch (LimitException | ModelException e) {
                if (!stops(e)) asked.add(new AskedAgain(newer, Word.UNREADABLE, 0));
            }
        }
        return asked;
    }

    private static List<Row> judged(Question question, List<Row> rows) {
        Map<String, Row> byAddress = rows.stream().filter(row -> row.note().isPresent())
                .collect(Collectors.toMap(row -> row.page().page().url(), Function.identity()));
        List<Reading> readings = byAddress.values().stream().map(Row::reading).toList();
        Map<String, Judged> judged = new Sources(question.text(), readings).judge().stream()
                .collect(Collectors.toMap(j -> address(j.reading()), Function.identity()));
        return rows.stream().map(row -> Optional.ofNullable(judged.get(row.page().page().url()))
                .map(j -> row.with(j.standing(), j.because().map(r -> byAddress.get(address(r)).page())))
                .orElse(row)).toList();
    }

    private static String address(Reading reading) {
        return reading.page().url();
    }

    /** What is searched for a finding: the sentence that answers, and those that tell how. */
    private static String words(Row finding) {
        return finding.reading().says() + " " + finding.reading().how();
    }

    private boolean stopped() {
        return ended != Ended.SEARCHED;
    }

    /** Does this end the run? A single page that doesn't fit the window doesn't. */
    private boolean stops(RuntimeException e) {
        if (e instanceof LimitException refused && refused.limit() == Limit.CONTEXT) return false;
        ended = e instanceof LimitException ? Ended.RUN_LIMIT : Ended.NO_MODEL;
        return true;
    }
}
