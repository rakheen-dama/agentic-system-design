package com.agenticsystemdesign.deepresearchagent.question;

import static com.agenticsystemdesign.deepresearchagent.question.Question.check;

import com.agenticsystemdesign.deepresearchagent.search.OneLine;
import java.time.LocalDate;

/**
 * What somebody wants to know, and for which day.
 *
 * @param asks  what the town asks
 * @param sold  what somebody could sell here, such as "street lights"
 * @param on    the day: later pages aren't there yet
 * @param since older pages aren't used
 */
public record Asked(String asks, String sold, LocalDate on, LocalDate since) {

    /** @throws IllegalArgumentException if something is missing or too long; the message says what */
    public Asked {
        checkAsks(asks);
        check(sold != null && !sold.isBlank() && sold.length() <= 60 && sold.equals(OneLine.of(sold)),
                "sold: one line of 1 to 60 characters");
        check(on != null && since != null && !since.isAfter(on), "on and since are days, and since isn't later");
        check(since.getYear() > 0, "since: a day from the year 1 on");
    }

    /** @throws IllegalArgumentException unless it is something that can be asked */
    public static void checkAsks(String asks) {
        check(asks != null && !asks.isBlank() && asks.length() <= 500 && asks.equals(OneLine.of(asks)),
                "asks: one line of 1 to 500 characters");
    }
}
