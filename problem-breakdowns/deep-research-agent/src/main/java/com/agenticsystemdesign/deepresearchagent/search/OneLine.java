package com.agenticsystemdesign.deepresearchagent.search;

import java.util.regex.Pattern;

/**
 * What a page says, on one line: no line breaks, no control characters and none that turn the direction of
 * writing. So nothing on a page can look like a line of ours, in a prompt, in a report or on a terminal.
 */
public final class OneLine {

    private static final Pattern HAS_NO_WIDTH = Pattern.compile("\\p{Cf}"); // turns the direction, joins, hides
    private static final Pattern BREAKS_OR_CONTROLS = Pattern.compile("[\\p{Cc}\\p{Cs}\\p{Co}\\p{Cn}\\p{Z}]+");

    private OneLine() { }

    public static String of(String text) {
        return BREAKS_OR_CONTROLS.matcher(HAS_NO_WIDTH.matcher(text).replaceAll("")).replaceAll(" ").strip();
    }
}
