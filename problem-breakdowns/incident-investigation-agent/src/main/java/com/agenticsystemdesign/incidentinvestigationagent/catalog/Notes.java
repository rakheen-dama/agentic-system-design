package com.agenticsystemdesign.incidentinvestigationagent.catalog;

import java.time.Instant;
import java.util.List;

/**
 * Notes from earlier investigations. Guarantee: a search sees only notes of the given service written at or before
 * {@code asOf}, so a replay can't read the note its own incident produced.
 */
public interface Notes {

    /** The {@code k} best full-text matches for {@code text} among the service's notes up to {@code asOf}. */
    List<Note> find(String service, String text, Instant asOf, int k);
}
