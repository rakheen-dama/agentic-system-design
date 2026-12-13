package com.agenticsystemdesign.agentsandharnesses.contracts;

/**
 * Who can read what the run produces. Decides, with the requester, which tools exist for the run. Fails closed:
 * an issue whose visibility is missing or unknown counts as {@link #PUBLIC}.
 */
public enum Audience {
    PRIVATE,
    /** Untrusted input: the scope never includes tools that read sensitive data (Rule of Two). */
    PUBLIC;

    /** Only an explicit "private" is private. */
    public static Audience of(String visibility) {
        return visibility != null && visibility.strip().equalsIgnoreCase("private") ? PRIVATE : PUBLIC;
    }
}
