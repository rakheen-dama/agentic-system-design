package com.agenticsystemdesign.agentsandharnesses.contracts;

import java.util.List;

/**
 * Code to run in the sandbox: a command over a throwaway copy of a directory.
 *
 * @param label         names the container (one per activity), so a retried or crashed attempt's container can be
 *                      found and killed
 * @param hostDirectory an absolute host path: mounted read-only, and copied into the job's own size-capped
 *                      /workspace, its working directory. Nothing the job writes reaches the host; its output is what
 *                      it prints
 * @param command       argv inside the container
 * @param timeoutMillis the container is killed after this long
 */
public record SandboxJob(String label, String hostDirectory, List<String> command, long timeoutMillis) {

    public SandboxJob {
        command = List.copyOf(command);
    }
}
