package com.agenticsystemdesign.deepresearchagent.research;

/** What became of a page that a search brought. Every page has one of these, read or not. */
public enum Outcome {

    /** It was read, and it says something to the question. */
    ANSWERS,
    NOTHING_ABOUT_IT,
    /** It was read, and the model's reply couldn't be used. */
    UNREADABLE,
    /** The run's limit came first, or the model didn't answer. */
    NOT_READ,
    NONE_OF_ITS_WORDS,
    TOO_LONG,
    TOO_OLD,
    NO_DATE
}
