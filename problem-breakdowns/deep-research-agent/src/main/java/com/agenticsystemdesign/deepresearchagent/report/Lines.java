package com.agenticsystemdesign.deepresearchagent.report;

import com.agenticsystemdesign.deepresearchagent.search.OneLine;
import com.agenticsystemdesign.deepresearchagent.search.Page;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 *  Text of at most {@value #WIDTH} columns. What comes from a page goes through {@link #quote} or {@link
 * #name}.
 */
final class Lines {

    static final int WIDTH = 110;
    private static final DateTimeFormatter SHORT = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter LONG = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH);

    private final List<String> lines = new ArrayList<>();

    /** One line, as it is. */
    void add(String line) {
        lines.add(line);
    }

    /** A sentence of ours, on as many lines as it takes. The first begins with the spaces that it has. */
    void wrap(String text, String indent) {
        StringBuilder line = new StringBuilder();
        String words = text.stripLeading();
        String start = text.substring(0, text.length() - words.length());
        for (String word : words.split(" +")) {
            for (String part : parts(word)) {
                if (!line.isEmpty() && start.length() + line.length() + 1 + part.length() > WIDTH) {
                    add(start + line);
                    start = indent;
                    line.setLength(0);
                }
                line.append(line.isEmpty() ? "" : " ").append(part);
            }
        }
        add(start + line);
    }

    /** A word of a page's may be longer than any line. */
    private static List<String> parts(String word) {
        List<String> parts = new ArrayList<>();
        int most = WIDTH - 10;
        for (int i = 0; i < Math.max(1, word.length()); i += most) {
            parts.add(word.substring(i, Math.min(word.length(), i + most)));
        }
        return parts;
    }

    /** A page's words, on one line and in quotation marks. */
    static String quote(String words, int most) {
        return "\"" + shortened(OneLine.of(words), most) + "\"";
    }

    /** Whose page it is, and from which day. */
    static String name(Page page) {
        return site(page) + ", " + SHORT.format(page.published());
    }

    static String site(Page page) {
        return shortened(page.site().replaceFirst("\\.example$", ""), 60);
    }

    static String day(LocalDate day) {
        return LONG.format(day);
    }

    static String shortened(String text, int most) {
        if (text.length() <= most) return text;
        String cut = text.substring(0, most - 4);
        return (cut.contains(" ") ? cut.substring(0, cut.lastIndexOf(' ')) : cut) + " ...";
    }

    static String count(long number, String one, String many) {
        return number + " " + (number == 1 ? one : many);
    }

    @Override
    public String toString() {
        return String.join("\n", lines);
    }
}
