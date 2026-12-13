package com.agenticsystemdesign.agentsandharnesses.contracts;

/**
 * A tool result the workflow writes itself, for a call no tool activity answered: one it refused before scheduling
 * anything, one whose activity failed for good, or {@code investigate} (a child workflow). Every call the model makes
 * gets exactly one result linked by its id (providers refuse a conversation with a call left unanswered), so these
 * travel in the next {@link ModelTurnRequest} and are recorded as tool results before the model is asked again.
 *
 * @param callId   the call this answers
 * @param toolName the name the model used (for the record and an artifact excerpt; may be unknown)
 * @param text     what the model reads, e.g. "Refused: read_prod_logs is not a tool of this run."
 */
public record HarnessResult(String callId, String toolName, String text) {
}
