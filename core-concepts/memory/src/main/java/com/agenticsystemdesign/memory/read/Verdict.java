package com.agenticsystemdesign.memory.read;

/**
 * How the model describes one sentence. It says nothing about what should happen: {@link Effect} works that out.
 *
 * @param file null when the file had nothing to compare the sentence with
 */
public record Verdict(About about, Time time, File file) {

    /** Whose situation does it describe? */
    public enum About { THIS_CUSTOMER, OTHER }

    /** When does it hold? */
    public enum Time { NOW_ON, FROM_DATE, SHORT_TIME, LONG_AGO, OPEN }

    /** Compared with what the file says, it is the same, something else, or one more detail. */
    public enum File { SAME, DIFFERENT, EXTRA }
}
