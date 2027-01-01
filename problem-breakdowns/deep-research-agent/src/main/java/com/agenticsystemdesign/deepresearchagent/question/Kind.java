package com.agenticsystemdesign.deepresearchagent.question;

import java.util.Locale;
import java.util.regex.Pattern;

/** What an answer is: a number of percent, or yes or no. */
public enum Kind {

    PERCENT, YES_NO;

    private static final Pattern ASKS_FOR_A_NUMBER = Pattern.compile("how many percent|percent of");

    /** What a proposed question asks for, read from its words. */
    public static Kind of(String question) {
        return ASKS_FOR_A_NUMBER.matcher(question.toLowerCase(Locale.ROOT)).find() ? PERCENT : YES_NO;
    }
}
