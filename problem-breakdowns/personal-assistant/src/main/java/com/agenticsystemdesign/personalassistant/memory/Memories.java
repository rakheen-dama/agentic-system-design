package com.agenticsystemdesign.personalassistant.memory;

import com.agenticsystemdesign.personalassistant.cell.Cell;
import java.time.LocalDate;
import java.util.List;

/** Port (WP-C): opens a cell's {@link Memory}, and seeds one (the benchmark's starting memories). */
public interface Memories {

    record SeedNote(String title, String body, LocalDate happenedOn) { }

    Memory of(Cell cell);

    /** Writes these facts and notes into the cell's memory as they are (no job, no evidence check): test setup only. */
    void seed(Cell cell, List<Memory.ProfileFact> profile, List<SeedNote> notes);
}
