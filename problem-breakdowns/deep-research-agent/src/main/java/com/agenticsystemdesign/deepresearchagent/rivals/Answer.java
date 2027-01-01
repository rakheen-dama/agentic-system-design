package com.agenticsystemdesign.deepresearchagent.rivals;

import java.util.List;

/**
 * What a rival answers.
 *
 * @param says    a number of percent, YES, NO, THEY_DISAGREE, NOT_KNOWN, NO_USABLE_REPLY, or STOPPED by a limit of ours;
 *                REPORT if the whole of what the town asks was answered
 * @param sources how many independent sources it counts
 * @param why     its own words
 * @param lines   what {@code GET /reports/{id}} prints: what it did on the way, and its reply
 */
public record Answer(String says, int sources, String why, List<String> lines) {

    public Answer {
        lines = List.copyOf(lines);
    }
}
