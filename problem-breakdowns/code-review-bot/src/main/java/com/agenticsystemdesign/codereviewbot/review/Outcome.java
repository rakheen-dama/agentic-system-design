package com.agenticsystemdesign.codereviewbot.review;

/** How a review ended. Every review ends in one of these, and says so on the pull request. */
public enum Outcome {
    /** At least one bug survived verification. */
    FINDINGS,
    /** The review finished and none did. */
    NO_BUGS,
    /** A limit or a failure cut the review short: what was verified is posted, and the gap is stated. */
    INCOMPLETE,
    /** The pull request moved on: its author is asked to request another review. */
    SUPERSEDED;

    /** Before the publisher looks at the pull request's head. Silence about a cut-short review is not an option. */
    static Outcome of(boolean complete, int supported) {
        return !complete ? INCOMPLETE : supported > 0 ? FINDINGS : NO_BUGS;
    }
}
