package com.agenticsystemdesign.codereviewbot.snapshot;

import java.util.List;
import java.util.stream.Stream;

/**
 * A file's lines as git and GitHub count them: ended by a line feed and nothing else. Java's own {@code lines()} also
 * splits at a lone carriage return, and every number after one would then point at the wrong line.
 */
public final class Lines {

    private Lines() { }

    public static List<String> of(String text) {
        if (text.isEmpty()) {
            return List.of();
        }
        String whole = text.endsWith("\n") ? text.substring(0, text.length() - 1) : text;
        return Stream.of(whole.split("\n", -1)).map(line -> line.endsWith("\r") ? line.substring(0, line.length() - 1) : line)
                .map(line -> line.replace('\r', '\u240d').replace('\u2028', ' ').replace('\u2029', ' ')).toList();
    }

    /** Whether a file's name can be shown: one with a line break or a hidden character could write text of its own. */
    public static boolean printable(String name) {
        return name.codePoints().noneMatch(c -> Character.isISOControl(c) || Character.getType(c) == Character.FORMAT
                || c == 0x2028 || c == 0x2029);
    }
}
