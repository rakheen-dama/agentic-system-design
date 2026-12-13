package com.agenticsystemdesign.agentsandharnesses.contracts;

/**
 * What the workflow needs to know about a tool call. The result itself is in the run record (or an artifact),
 * never in workflow history.
 *
 * @param callId      the call this answers
 * @param status      OK, ERROR (the model can fix it: bad path, garbled arguments) or REFUSED (outside policy)
 * @param resultHash  sha256 of tool + arguments + result: three equal hashes in a row is a repeat
 * @param readOnly    whether the call left the workspace unchanged
 * @param editApplied an edit was recorded: the workflow bumps {@link WorkspaceRef#editCount()}
 * @param noteLine    one line for progress notes and findings ("edit_file src/shop/Checkout.java: ok")
 */
public record ToolOutcome(String callId, Status status, String resultHash, boolean readOnly, boolean editApplied,
                          String noteLine) {

    public enum Status { OK, ERROR, REFUSED }
}
