package com.agenticsystemdesign.guiagent.browser;

/**
 * What the driver can say about one press. Only {@link #CHANGED} and {@link #NOT_PRESSED} say that nothing reached the
 * page, and the driver only says them when it knows: every check before the mouse moves failed, or the guard in the page
 * stopped the press from its first event on. Anything else that went wrong, an error or silence included, is
 * {@link #UNKNOWN}.
 */
public enum Verdict {
    /** The click went through to the button, and it still read as the agent was shown it. */
    PRESSED,
    /**
     * The guard stopped the press: what the agent was shown about this button had changed. No down, up or click
     * reached the page. The mouse's way onto the button (pointerover, pointerenter, mouseover, pointermove) isn't
     * checked, so a page that acts on hover isn't covered.
     */
    CHANGED,
    /** The mouse was never used: the number is unknown, or the button is gone, disabled or covered. */
    NOT_PRESSED,
    /** It may have landed. Never pressed again: a freshly loaded page or a person settles it. */
    UNKNOWN;

    /** The one case in which pressing again can't do something twice. */
    public boolean nothingDelivered() {
        return this == CHANGED || this == NOT_PRESSED;
    }
}
