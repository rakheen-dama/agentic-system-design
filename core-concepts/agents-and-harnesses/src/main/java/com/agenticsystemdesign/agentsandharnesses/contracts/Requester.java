package com.agenticsystemdesign.agentsandharnesses.contracts;

/**
 * Who asked for a run, or who decided a proposal.
 *
 * @param name the person's id (a request header here; production uses OIDC)
 * @param role resolved by the harness from configuration at the edge, then carried in the payload
 */
public record Requester(String name, Role role) {
}
