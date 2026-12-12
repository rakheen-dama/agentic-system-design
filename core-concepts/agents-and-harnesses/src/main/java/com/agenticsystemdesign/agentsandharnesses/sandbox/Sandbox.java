package com.agenticsystemdesign.agentsandharnesses.sandbox;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

/**
 * Runs a command where it can only touch the workspace. The path guard checks the paths the model gives to the file
 * tools; it can't see what a running test does. The sandbox constrains the process itself, and every child it
 * starts.
 */
public interface Sandbox {

    /**
     * @param owner the task the command belongs to: a later attempt on the same task can stop it (see stopAll)
     * @param stdin text for the process's standard input, or null for none (it reads end-of-file)
     */
    Result run(Path workspace, List<String> argv, Duration timeout, String owner, String stdin);

    /** Stops every command still running for this owner. Returns how many were stopped. */
    int stopAll(String owner);

    /**
     * @param unavailable the sandbox couldn't run the command at all (Docker down, image missing): nothing ran
     * @param command     the exact docker command, for the trace and the demo
     */
    record Result(int exitCode, String output, boolean timedOut, boolean unavailable, long ms, String command) {

        public boolean passed() {
            return !unavailable && !timedOut && exitCode == 0;
        }
    }
}
