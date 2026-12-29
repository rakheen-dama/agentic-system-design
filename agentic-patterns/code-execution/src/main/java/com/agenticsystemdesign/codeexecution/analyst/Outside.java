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
    static final int LONGEST = 200;
    /** With the mark in front, a line fits into 80 columns: a terminal's usual width when it is opened. */
    static final int WIDTH = 76;

    private Outside() { }

    public static String show(String text) {
        String[] lines = text.stripTrailing().split("\r\n|[\n\r\\x{85}\\x{2028}\\x{2029}]", -1);
        String shown = Stream.of(lines).limit(LINES).map(Outside::plain).map(Outside::marked)
                .collect(Collectors.joining("\n"));
        return lines.length <= LINES ? shown
                : shown + "\n(" + lines.length + " lines in all, the first " + LINES + " shown)";
    }

    private static String plain(String line) {
        String whole = Normalizer.normalize(line, Normalizer.Form.NFC); // an accent that is a sign of its own joins its letter
        String start = whole.codePoints().limit(LONGEST)
                .mapToObj(c -> isHidden(c) ? "\\u{%x}".formatted(c) : Character.toString(c))
                .collect(Collectors.joining());
        return whole.codePointCount(0, whole.length()) > LONGEST ? start + " ..." : start;
    }

    /** What doesn't fit goes on in the next line, behind a mark of its own, and after a space if there is one. */
    private static String marked(String line) {
        List<String> pieces = new ArrayList<>();
        String rest = line;
        while (columns(rest) > WIDTH) {
            int end = 0;
            while (columns(rest.substring(0, rest.offsetByCodePoints(end, 1))) <= WIDTH) {
                end = rest.offsetByCodePoints(end, 1);
            }
            int space = rest.lastIndexOf(' ', end - 1) + 1;
            pieces.add(rest.substring(0, space > 0 ? space : end));
            rest = rest.substring(space > 0 ? space : end);
        }
        pieces.add(rest);
        return "  | " + String.join("\n  + ", pieces);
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
