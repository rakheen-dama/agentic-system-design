package com.agenticsystemdesign.codeexecution.sandbox;

import com.agenticsystemdesign.codeexecution.tools.Door;

/** A place where a program can run that nobody trusts. All it can reach is the door. */
public interface Sandbox {

    /** @param functions Python that turns the tools into functions, run before the program */
    Ended run(String functions, String program, Door door);

    /**
     * What came of one program.
     *
     * @param printed  all of it, or empty unless it finished
     * @param error    if it failed: the kind of error, as the container says it, so nobody's word for it
     * @param line     of the program, if the container named one; as little to be trusted
     * @param reason   if we stopped it, or if there was no sandbox: why, in our words
     * @param leftOver a container that may still be there, or null
     */
    record Ended(Ending ending, String printed, String error, Integer line, String reason, String leftOver) {

        static Ended finished(String printed) {
            return printed.isBlank() ? stopped("it ended without printing anything")
                    : new Ended(Ending.FINISHED, printed, null, null, null, null);
        }

        static Ended failed(String error, Integer line) {
            return new Ended(Ending.FAILED, "", error, line, null, null);
        }

        static Ended stopped(String reason) {
            return new Ended(Ending.STOPPED, "", null, null, reason, null);
        }

        static Ended noSandbox(String reason) {
            return new Ended(Ending.NO_SANDBOX, "", null, null, reason, null);
        }

        Ended leaving(String container) {
            return new Ended(ending, printed, error, line, reason, container);
        }
    }
}
