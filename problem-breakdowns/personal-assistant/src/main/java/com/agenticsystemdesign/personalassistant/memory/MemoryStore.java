package com.agenticsystemdesign.personalassistant.memory;

import com.agenticsystemdesign.personalassistant.AgentProperties;
import com.agenticsystemdesign.personalassistant.cell.Cell;
import java.util.List;
import org.springframework.stereotype.Component;

/** Opens a cell's memory ({@link JdbcMemory}, on the cell's own database), and seeds one for tests and benchmarks. */
@Component
class MemoryStore implements Memories {

    private final Embedder embedder;
    private final int candidates;

    MemoryStore(Embedder embedder, AgentProperties properties) {
        this.embedder = embedder;
        this.candidates = properties.memory().candidates();
    }

    @Override
    public JdbcMemory of(Cell cell) {
        return new JdbcMemory(cell, embedder, candidates);
    }

    @Override
    public void seed(Cell cell, List<Memory.ProfileFact> profile, List<SeedNote> notes) {
        JdbcMemory memory = of(cell);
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
