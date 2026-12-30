package com.agenticsystemdesign.codeexecution.analyst;

import com.agenticsystemdesign.codeexecution.sandbox.Belongings.LeftOver;
import com.agenticsystemdesign.codeexecution.sandbox.Ending;
import com.agenticsystemdesign.codeexecution.tools.Reads;
import java.util.List;

/**
 * One program or query that the model wrote, and what came of it.
 *
 * @param printed   only if it finished
 * @param stop      otherwise: why there is nothing, in our words
 * @param theirs    the same in the words of the database or of Docker, or null. They can repeat what the model wrote
 * @param line      where it stopped, counted from 1, or 0 if that isn't known
 * @param leftOvers what may still be there of its container
 */
public record Attempt(String code, Ending ending, String printed, String stop, String theirs, int line, Reads reads,
                      List<LeftOver> leftOvers) {

    static Attempt nothingWritten(String noun) {
        return new Attempt("", Ending.NOTHING_WRITTEN, "", "the reply had no complete " + noun, null, 0, Reads.NONE,
                List.of());
    }

    public boolean finished() {
        return ending == Ending.FINISHED;
    }

    /** Why it stopped, for the model: whoever says it best. */
    public String reason() {
        return theirs != null ? theirs : stop;
    }

    /** The line where it stopped, as the model wrote it, or empty. */
    String lineOfCode() {
        return line == 0 ? "" : code.split("\n", -1)[line - 1].strip();
    }
}
