package com.agenticsystemdesign.agentsandharnesses.contracts;

/**
 * The first entry of a run record: what the model is asked to do. Written by {@code RecordActivities.recordTask}
 * at seq 0 before the first model turn.
 *
 * @param issueId  the issue the task is about (its text is the fixture's, read by the activity)
 * @param question a subagent's question, or null for a main run (whose task is the issue)
 * @param subagent whether this record belongs to a subagent
 */
public record TaskRecord(String runId, String issueId, String question, boolean subagent) {
}
