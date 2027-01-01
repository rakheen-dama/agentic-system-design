package com.agenticsystemdesign.deepresearchagent.sources;

/** What an answer is worth. Each has exactly one of these, and only COUNTS is an independent source. */
public enum Standing {
    COUNTS, READ_IT_YOURSELF, SELLS_IT, SAID_BEFORE, COULD_BE_THE_SAME, NEWER_FINDING, TAKEN_BACK,
    IN_DOUBT, PASSES_IT_ON, DOESNT_SAY_HOW
}
