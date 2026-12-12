package com.agenticsystemdesign.agentsandharnesses.task;

import java.time.Instant;
import java.util.List;

/**
 * One run of the agent on one issue, as stored. Everything a worker needs to pick it up is here or in the run log.
 *
 * @param tools            the tools in scope, decided once when the task was created (see tools.ToolScope)
 * @param attempt          the fencing token: bumped on every claim; a write with an older attempt is refused
 * @param compactedThrough messages up to this sequence number are replaced by {@code progressNote} in the prompt
 */
public record Task(String id, String issueId, String requester, Audience audience, List<String> tools,
                   TaskStatus status, String verification, String stopReason, String report, int maxTurns,
                   double budgetUsd, long softDeadlineMs, long hardDeadlineMs, int turns, long activeMs,
                   boolean wrapUpSent, String leaseOwner, Instant leaseUntil, int attempt, int compactedThrough,
                   String progressNote, Instant createdAt) { }
