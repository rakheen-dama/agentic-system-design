package com.agenticsystemdesign.codeexecution.analyst;

import com.agenticsystemdesign.codeexecution.sandbox.Ending;
import com.agenticsystemdesign.codeexecution.tools.Reads;

/**
 * One program or query that the model wrote, and what came of it.
 *
 * @param printed  only if it finished
 * @param stop     otherwise: why there is nothing, in our words
 * @param line     where it stopped, counted from 1, or 0 if that isn't known
 * @param leftOver a container that may still be there, or null
 */
public record Attempt(String code, Ending ending, String printed, String stop, int line, Reads reads, String leftOver) {

    static Attempt nothingWritten(String noun) {
        return new Attempt("", Ending.NOTHING_WRITTEN, "", "the reply had no complete " + noun, 0, Reads.NONE, null);
    }

    public boolean finished() {
        return ending == Ending.FINISHED;
    }

    /** The line where it stopped, as the model wrote it, or empty. */
    String lineOfCode() {
        return line == 0 ? "" : code.split("\n", -1)[line - 1].strip();
    }
}
