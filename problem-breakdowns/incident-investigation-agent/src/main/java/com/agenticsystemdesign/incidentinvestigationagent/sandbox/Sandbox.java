package com.agenticsystemdesign.incidentinvestigationagent.sandbox;

/**
 * Runs untrusted code (a repo at a revision plus a captured request). Guarantee (WP-W): a throwaway container with
 * no network, a read-only root, no capabilities, a pid and memory limit, an unprivileged user and a time limit,
 * started only by the worker on the {@code sandbox} queue.
 */
public interface Sandbox {

    ExperimentResult run(ExperimentJob job);
}
