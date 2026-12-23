package com.agenticsystemdesign.codereviewbot.snapshot;

/** The two revisions a review compares. */
public enum Side {
    /** The code before the pull request. */
    BASE,
    /** The code with it. */
    HEAD
}
