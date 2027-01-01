package com.agenticsystemdesign.deepresearchagent.research;

import com.agenticsystemdesign.deepresearchagent.question.Question;
import com.agenticsystemdesign.deepresearchagent.search.Page;
import com.agenticsystemdesign.deepresearchagent.search.Web;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 *  The two searches that every question gets. Code words them, and code says which of their pages aren't
 * read.
 */
public final class TwoSearches {

    /** How many results are looked at, here and when code looks for an older page. */
    public static final int RESULTS = 10;

    /** So that the page still fits the reader's window, whatever its letters are. */
    static final int LONGEST_PAGE = 12_000;

    private static final String SECOND = " measured counted compared study audit survey";

    /**
     * @param search the search that brought it first, 1 or 2
     * @param unread why it isn't read; empty if it is
     */
    public record Brought(Page page, int search, Optional<Outcome> unread) { }

    private TwoSearches() { }

    public static List<String> words(Question question) {
        return List.of(question.text(), question.text() + SECOND);
    }

    public static List<Brought> bring(Question question, LocalDate since, Web web) {
        List<Brought> brought = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int search = 0;
        for (String words : words(question)) {
            search++;
            for (Web.Hit hit : web.search(words, RESULTS)) {
                if (seen.add(hit.url())) {
                    Page page = web.open(hit.url());
                    brought.add(new Brought(page, search, unread(page, question, since)));
                }
            }
        }
        return brought;
    }

    static Optional<Outcome> unread(Page page, Question question, LocalDate since) {
        if (page.published() == null) return Optional.of(Outcome.NO_DATE);
        if (page.published().isBefore(since)) return Optional.of(Outcome.TOO_OLD);
        if (!question.hasAWordOn(page)) return Optional.of(Outcome.NONE_OF_ITS_WORDS);
        if (page.text().length() > LONGEST_PAGE) return Optional.of(Outcome.TOO_LONG);
        return Optional.empty();
    }
}
