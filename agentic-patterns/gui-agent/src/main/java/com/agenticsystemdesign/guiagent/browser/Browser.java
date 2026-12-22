package com.agenticsystemdesign.guiagent.browser;

/**
 * One browser for one run: it can open a page, look at it and press a number from the last look. It decides nothing.
 * Closing it ends the browser and everything in it.
 */
public interface Browser extends AutoCloseable {

    /** @return the HTTP status of the page, 0 if there was none */
    int open(String url);

    Look look();

    /**
     * Presses one element of the last look. Never throws for the press itself: whatever can't be known is
     * {@link Verdict#UNKNOWN}.
     *
     * @param guarded false only for the demo's side without the pattern: a plain Playwright click
     */
    Pressed press(int number, boolean guarded);

    @Override
    void close();

    record Pressed(Verdict verdict, String detail) { }
}
