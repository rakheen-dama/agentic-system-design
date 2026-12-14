package com.agenticsystemdesign.supportagent.cases;

import java.util.List;

/**
 * Port (WP1): the append-only {@code case_events} table.
 *
 * <p>Guarantee: seq numbers of one case are handed out under the case row's lock in the same transaction as the
 * insert, so they commit in seq order; a reader that saw seq n has seen every event before it. Appends are idempotent
 * by {@code (case_id, dedupe_key)}. After a commit, live streams of the case are woken ({@link LiveStream}).
 */
public interface CaseEventLog {

    /** Appends the event, or returns the one already appended with the same dedupe key. */
    CaseEvent append(EventDraft draft);

    /** Events after {@code afterSeq}, in seq order; INTERNAL ones only if asked. */
    List<CaseEvent> after(String caseId, long afterSeq, boolean includeInternal);

    /** The newest event of this type, if any (e.g. the last compaction marker). */
    java.util.Optional<CaseEvent> latest(String caseId, EventType type);

    /** The event appended with this dedupe key, if any (how a retried activity finds the work it already did). */
    java.util.Optional<CaseEvent> byDedupeKey(String caseId, String dedupeKey);
}
