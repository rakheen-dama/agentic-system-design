package com.agenticsystemdesign.agentsandharnesses.contracts;

/**
 * The run's recorded edits replayed on a new base.
 *
 * @param workspace the workspace on the new base (CLEAN), else the old one
 * @param conflict  which edit no longer applies and why (CONFLICT), else null
 */
public record RebaseResult(Kind kind, WorkspaceRef workspace, String conflict) {

    public enum Kind { CLEAN, CONFLICT }
}
