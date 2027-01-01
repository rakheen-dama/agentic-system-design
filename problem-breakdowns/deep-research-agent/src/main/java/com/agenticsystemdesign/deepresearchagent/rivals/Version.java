package com.agenticsystemdesign.deepresearchagent.rivals;

/** Who answers. */
public enum Version {
    /** This module. */
    SOURCES,
    ONE_AGENT,
    /** The same, told everything that this module's code knows. */
    CAREFUL_AGENT,
    /** One prompt with all pages of the two searches, and a row for each. */
    ONE_PROMPT
}
