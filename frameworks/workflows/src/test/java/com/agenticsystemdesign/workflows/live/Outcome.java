package com.agenticsystemdesign.workflows.live;

/** What became of one run. A call that failed and a reply that nobody could use are never right or wrong. */
enum Outcome {
    RIGHT("right"),
    RIGHT_TEAM("right team, or rightly asked"),
    GUESSED("guessed: a team started, and nobody asked"),
    ASKED_NEEDLESSLY("asked needlessly"),
    WRONG_TEAM("wrong team"),
    RIGHTLY_STOPPED("rightly stopped"),
    WRONGLY_STOPPED("wrongly stopped"),
    WRONG("wrong, and nothing says so"),
    FOR_THE_READER("changed: a reader has to grade it"),
    REPORTED("not done, and says so"),
    STOPPED_EARLY("ended early: a reply that can't be used, or a limit"),
    CALL_FAILED("a model call failed");

    final String text;

    Outcome(String text) {
        this.text = text;
    }
}
