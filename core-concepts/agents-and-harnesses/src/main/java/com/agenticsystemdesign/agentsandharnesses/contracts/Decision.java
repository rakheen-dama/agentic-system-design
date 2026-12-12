package com.agenticsystemdesign.agentsandharnesses.contracts;

/**
 * A maintainer's answer to a proposal, sent as a Temporal Update. The workflow's validator accepts it only for the
 * hash it is waiting on and only from a maintainer; a rejected Update is never written to history.
 *
 * @param snapshotHash the hash the decider looked at; a decision for any other hash is refused
 * @param decidedBy    who decided, with the role the harness resolved for them
 */
public record Decision(String snapshotHash, Requester decidedBy, boolean approved, String comment) {
}
