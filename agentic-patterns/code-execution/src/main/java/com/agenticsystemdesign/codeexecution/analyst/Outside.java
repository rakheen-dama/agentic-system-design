package com.agenticsystemdesign.codeexecution.analyst;

import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Text that isn't ours, made safe to print: a mark in front of every line, and what can't be seen, such as the codes
 * that move a cursor, written out.
 */
public final class Outside {

    static final int LINES = 60;
    static final int WIDTH = 200;

    private Outside() { }

    public static String show(String text) {
        String[] lines = text.stripTrailing().split("\r\n|[\n\r\\x{85}\\x{2028}\\x{2029}]", -1);
        String shown = Stream.of(lines).limit(LINES).map(line -> "  | " + plain(line))
                .collect(Collectors.joining("\n"));
        return lines.length <= LINES ? shown
                : shown + "\n(" + lines.length + " lines in all, the first " + LINES + " shown)";
    }

    private static String plain(String line) {
        String start = line.codePoints().limit(WIDTH)
                .mapToObj(c -> isHidden(c) ? "\\u{%x}".formatted(c) : Character.toString(c))
                .collect(Collectors.joining());
        return line.codePointCount(0, line.length()) > WIDTH ? start + " ..." : start;
    }

    private static boolean isHidden(int c) {
        return switch (Character.getType(c)) {
            case Character.CONTROL, Character.FORMAT, Character.SURROGATE, Character.PRIVATE_USE,
                    Character.UNASSIGNED -> true;
            default -> false;
        };
    }
}
