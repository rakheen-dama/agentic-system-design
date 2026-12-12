package com.agenticsystemdesign.agentsandharnesses.contracts;

/**
 * Port: where code the agent wrote runs. No network, no host access beyond the mounted copy, no persistence, killed
 * at its time limit. Laptop: a hardened {@code docker run}; production: a microVM or gVisor per run.
 */
public interface Sandbox {

    /** @throws SandboxUnavailableException when nothing can run at all */
    SandboxResult run(SandboxJob job);
}
