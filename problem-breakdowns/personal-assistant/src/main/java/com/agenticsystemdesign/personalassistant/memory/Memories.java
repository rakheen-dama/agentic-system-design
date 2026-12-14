package com.agenticsystemdesign.personalassistant.memory;

import com.agenticsystemdesign.personalassistant.AgentProperties;
import com.agenticsystemdesign.personalassistant.cell.Cell;
import java.time.LocalDate;
import java.util.List;
import org.springframework.stereotype.Component;

/** Opens a cell's {@link Memory} (on the cell's own database), and seeds one for tests and benchmarks. */
@Component
public class Memories {

    public record SeedNote(String title, String body, LocalDate happenedOn) { }

    private final Embedder embedder;
    private final int candidates;

    Memories(Embedder embedder, AgentProperties properties) {
        this.embedder = embedder;
        this.candidates = properties.memory().candidates();
    }

    public Memory of(Cell cell) {
        return new Memory(cell, embedder, candidates);
    }

    /** Writes these facts and notes into the cell's memory as they are (no job, no evidence check): test setup only. */
    public void seed(Cell cell, List<Memory.ProfileFact> profile, List<SeedNote> notes) {
        Memory memory = of(cell);
        List<float[]> embeddings = notes.stream().map(n -> embedder.note(n.title(), n.body())).toList();
        cell.tx().executeWithoutResult(status -> {
            profile.forEach(f -> memory.setFact(f.key(), f.value(), "(seeded)", null));
            for (int i = 0; i < notes.size(); i++) {
                SeedNote n = notes.get(i);
                memory.addNote(n.title(), n.body(), n.happenedOn(), null, embeddings.get(i));
            }
        });
    }
}
