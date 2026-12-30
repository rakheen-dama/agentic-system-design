package com.agenticsystemdesign.codeexecution.analyst;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Text that isn't ours, made safe to print: a mark in front of every line, what can't be seen, such as the codes that
 * move a cursor, written out, and no line so long that a terminal would start a new one without the mark.
 */
public final class Outside {

    static final int LINES = 60;
    /** With the mark in front, a line fits into 80 columns: a terminal's usual width when it is opened. */
    static final int WIDTH = 76;

    private Outside() { }

    /** For the screen. */
    public static String show(String text) {
        List<String> shown = lines(text).flatMap(line -> marked(line).stream()).toList();
        return shown.size() <= LINES ? String.join("\n", shown)
                : String.join("\n", shown.subList(0, LINES)) + "\n(" + shown.size() + " lines in all, the first " + LINES
                        + " shown)";
    }

    /** For a file that somebody reads to judge the text: nothing is left out, and no line is broken. */
    public static String whole(String text) {
        return lines(text).map(line -> "  | " + line).collect(Collectors.joining("\n"));
    }

    private static Stream<String> lines(String text) {
        return Stream.of(text.stripTrailing().split("\r\n|[\n\r\\x{85}\\x{2028}\\x{2029}]", -1)).map(Outside::plain);
    }

    private static String plain(String line) {
        return Normalizer.normalize(line, Normalizer.Form.NFC).codePoints() // an accent of its own joins its letter
                .mapToObj(c -> isHidden(c) ? "\\u{%x}".formatted(c) : Character.toString(c))
                .collect(Collectors.joining());
    }

    /** What doesn't fit goes on in the next line, behind a mark of its own: after a space or a comma, if there is one. */
    private static List<String> marked(String line) {
        List<String> pieces = new ArrayList<>();
        String mark = "  | ";
        int start = 0;
        int gap = 0;
        for (int i = 0; i < line.length(); i = line.offsetByCodePoints(i, 1)) {
            if (columns(line.substring(start, line.offsetByCodePoints(i, 1))) > WIDTH) {
                int end = gap > start ? gap : i;
                pieces.add(mark + line.substring(start, end));
                mark = "  + ";
                start = end;
            }
            if (line.charAt(i) == ' ' || line.charAt(i) == ',') {
                gap = i + 1;
            }
        }
        pieces.add(mark + line.substring(start));
        return pieces;
    }

    /** Chinese letters and pictures take two columns. Whatever isn't sure to take one counts as two. */
    private static int columns(String text) {
        return text.codePoints().map(c -> c < 0x1100 ? 1 : 2).sum();
    }

    private static boolean isHidden(int c) {
        return switch (Character.getType(c)) {
            case Character.CONTROL, Character.FORMAT, Character.SURROGATE, Character.PRIVATE_USE, Character.UNASSIGNED,
                    Character.NON_SPACING_MARK, Character.ENCLOSING_MARK -> true;
            case Character.SPACE_SEPARATOR -> c != ' ';
            default -> c == 0x115f || c == 0x1160 || c == 0x3164 || c == 0xffa0 || c == 0x2800; // letters that show nothing
        };
    }
}
