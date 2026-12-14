package com.agenticsystemdesign.personalassistant.support;

import com.agenticsystemdesign.personalassistant.cell.Cell;
import com.agenticsystemdesign.personalassistant.memory.Memories;
import com.agenticsystemdesign.personalassistant.memory.Memory;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A stand-in for WP-C's memory, for WP-B's tests only: what a test seeds, per user, in a map. Search returns the
 * user's notes within the dates, in seed order (no ranking). Integration replaces it with the real memory.
 */
public class FakeMemories implements Memories {

    private final Map<String, List<Memory.ProfileFact>> profiles = new ConcurrentHashMap<>();
    private final Map<String, List<SeedNote>> notes = new ConcurrentHashMap<>();

    @Override
    public Memory of(Cell cell) {
        String user = cell.userId();
        return new Memory() {
            @Override
            public List<ProfileFact> profile() {
                return profiles.getOrDefault(user, List.of());
            }

            @Override
            public List<NoteHit> search(String query, LocalDate from, LocalDate to, int k) {
                var all = notes.getOrDefault(user, List.of());
                return all.stream()
                        .filter(n -> from == null || !n.happenedOn().isBefore(from))
                        .filter(n -> to == null || !n.happenedOn().isAfter(to))
                        .limit(k)
                        .map(n -> new NoteHit(all.indexOf(n) + 1, n.title(), n.body(), n.happenedOn(), null))
                        .toList();
            }
        };
    }

    @Override
    public void seed(Cell cell, List<Memory.ProfileFact> profile, List<SeedNote> seeded) {
        profiles.put(cell.userId(), List.copyOf(profile));
        notes.put(cell.userId(), List.copyOf(seeded));
    }
}
