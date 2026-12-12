package com.agenticsystemdesign.agentsandharnesses.contracts;

/**
 * A frozen workspace: what gets verified and what a maintainer approves are the same bytes.
 *
 * @param hash         sha256 over the base revision and every path and file of the tree
 * @param baseRevision the revision the edits were made on
 * @param editCount    how many recorded edits it contains
 * @param diff         unified diff against the base, for the proposal
 */
public record Snapshot(String hash, String baseRevision, int editCount, String diff) {
}
