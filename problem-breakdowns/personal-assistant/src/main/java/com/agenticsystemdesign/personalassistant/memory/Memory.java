package com.agenticsystemdesign.personalassistant.memory;

import java.time.LocalDate;
import java.util.List;

/**
 * Port (WP-C): the read side of one user's memory, for the context assembler and the {@code search_memory} tool.
 * Opened from a cell ({@link Memories#of}), so it reads that user's database only.
 */
public interface Memory {

    /** A current profile fact. */
    record ProfileFact(String key, String value) { }

    /**
     * A note found by a search: an excerpt, its date and where it came from (the agent may read the source task).
     */
    record NoteHit(long noteId, String title, String excerpt, LocalDate happenedOn, String sourceTaskId) { }

    /** The current profile (small, budgeted): loaded into every call. */
    List<ProfileFact> profile();

    /**
     * Notes matching {@code query} by words or meaning, optionally within dates, best first.
     *
     * @param from inclusive, or null
     * @param to   inclusive, or null
     */
    List<NoteHit> search(String query, LocalDate from, LocalDate to, int k);
}
