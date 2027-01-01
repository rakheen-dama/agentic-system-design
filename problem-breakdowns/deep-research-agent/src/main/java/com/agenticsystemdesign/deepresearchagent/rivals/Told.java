package com.agenticsystemdesign.deepresearchagent.rivals;

import com.agenticsystemdesign.deepresearchagent.search.OneLine;
import com.agenticsystemdesign.deepresearchagent.search.Page;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/** What the rivals are told in words: everything that this module's code knows. And how a page looks in their prompts. */
final class Told {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH);

    private Told() { }

    static String whoCounts(LocalDate since) {
        return "An independent source is somebody who found it out themselves: who measured, counted, compared"
                + " bills or asked people, and who doesn't sell the thing. Pages that repeat what somebody else"
                + " found out are not sources, however many they are, and most of them don't say that they repeat"
                + " it: you can tell by the same figure, the same trial, the same words. A seller's own figure is"
                + " a claim of the seller. A correction replaces what it corrects. Pages from before "
                + since.getYear() + " are too old and don't count.";
    }

    static String whenTheyAgree() {
        return " If at least three of four independent sources agree (numbers: within ten points), that is the"
                + " answer, for a number the middle one of theirs; the others don't change it. If nobody"
                + " independent found it out, the number of sources is 0.";
    }

    static String day(LocalDate day) {
        return DAY.format(day);
    }

    // ── A page in a prompt ───────────────────────────────────────────

    static String page(Page page) {
        return OneLine.of(page.title()) + "\n" + page.site() + ", " + date(page.published()) + ", by "
                + OneLine.of(page.author()) + "\n" + paragraphs(page.body().strip());
    }

    static String pages(Map<String, Page> byName) {
        return byName.entrySet().stream().map(one -> "[" + one.getKey() + "] " + page(one.getValue()))
                .collect(Collectors.joining("\n\n"));
    }

    static String date(LocalDate published) {
        return published == null ? "no date" : published.toString();
    }

    /** Somebody else's text, with its paragraphs: so it was measured. A page can pretend that another one begins on it. */
    static String paragraphs(String text) {
        return text.lines().map(OneLine::of).collect(Collectors.joining("\n"));
    }
}
