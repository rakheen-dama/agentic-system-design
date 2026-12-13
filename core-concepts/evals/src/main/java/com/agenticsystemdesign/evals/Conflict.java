package com.agenticsystemdesign.evals;

/**
 * The request is valid, but the current state refuses it: a draft or review item already reviewed, a run that isn't
 * COMPLETE yet. {@link ApiErrors} answers 409. Any other {@link IllegalStateException} is a server fault (500).
 */
public class Conflict extends IllegalStateException {

    public Conflict(String message) {
        super(message);
    }
}
