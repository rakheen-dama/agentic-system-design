package com.agenticsystemdesign.deepresearchagent.report;

import com.agenticsystemdesign.deepresearchagent.library.SavedPage;
import com.agenticsystemdesign.deepresearchagent.search.OneLine;

/**
 *  A saved page with its numbered sentences. Each begins with its number: nothing on the page can look like
 * our line.
 */
public final class PageText {

    private PageText() { }

    public static String of(SavedPage saved) {
        Lines lines = new Lines();
        lines.wrap(OneLine.of(saved.page().url()), "   ");
        lines.wrap("%s, by %s".formatted(saved.page().published() == null ? "no date"
                : Lines.day(saved.page().published()), OneLine.of(saved.page().author())), "   ");
        for (int nr = 1; nr <= saved.sentences().size(); nr++) {
            lines.wrap("%2d. %s".formatted(nr, OneLine.of(saved.sentence(nr))), "    ");
        }
        return lines + "\n";
    }
}
