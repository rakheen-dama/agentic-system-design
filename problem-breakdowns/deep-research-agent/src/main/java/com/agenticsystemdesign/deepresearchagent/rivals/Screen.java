package com.agenticsystemdesign.deepresearchagent.rivals;

import java.util.ArrayList;
import java.util.List;

/** Lines that fit a screen. */
public final class Screen {

    static final int WIDTH = 110;

    private Screen() { }

    static String cut(String line) {
        return line.length() <= WIDTH ? line : line.substring(0, WIDTH - 3).stripTrailing() + "...";
    }

    /** Every line begins with the indent; a word longer than a line is cut in two. */
    public static List<String> fold(String text, String indent) {
        int room = WIDTH - indent.length();
        List<String> lines = new ArrayList<>();
        String rest = text.strip();
        while (rest.length() > room) {
            int end = rest.lastIndexOf(' ', room);
            end = end <= 0 ? room : end;
            lines.add(indent + rest.substring(0, end));
            rest = rest.substring(end).strip();
        }
        lines.add(indent + rest);
        return lines;
    }
}
