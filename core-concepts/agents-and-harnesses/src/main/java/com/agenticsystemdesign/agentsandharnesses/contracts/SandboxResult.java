package com.agenticsystemdesign.agentsandharnesses.contracts;

/**
 * How a sandboxed command ended.
 *
 * @param exitCode   the process's exit code (137 when it was killed)
 * @param output     stdout and stderr interleaved, kept even when the container was killed
 * @param timedOut   killed at its time limit
 * @param durationMs wall time
 */
public record SandboxResult(int exitCode, String output, boolean timedOut, long durationMs) {
}
