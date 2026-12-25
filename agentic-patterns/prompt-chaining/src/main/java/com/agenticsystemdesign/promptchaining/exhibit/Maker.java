package com.agenticsystemdesign.promptchaining.exhibit;

/**
 * A line of the makers file: somebody who made things, and the years in which they worked.
 *
 * @param from the first working year
 * @param to   the last one
 */
public record Maker(String name, int from, int to) {

    public boolean workedIn(int year) {
        return from <= year && year <= to;
    }

    String surname() {
        return name.substring(name.lastIndexOf(' ') + 1);
    }
}
