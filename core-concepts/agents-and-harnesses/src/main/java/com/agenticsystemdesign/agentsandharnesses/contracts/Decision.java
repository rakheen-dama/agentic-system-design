package com.agenticsystemdesign.agentsandharnesses.contracts;

/**
 * A maintainer's answer to a proposal, sent as a Temporal Update. The workflow's validator accepts it only for the
 * hash it is waiting on and only from someone the run's frozen maintainer list names ({@link TaskSpec#maintainers()});
 * a rejected Update is never written to history.
 *
 * @param snapshotHash the hash the decider looked at; a decision for any other hash is refused
 * @param decidedBy    who decided. Only the name counts: the role is what the edge resolved, informational, since
 *                     anyone who can send the Update can write any role into it
 */
public record Decision(String snapshotHash, Requester decidedBy, boolean approved, String comment) {
}
