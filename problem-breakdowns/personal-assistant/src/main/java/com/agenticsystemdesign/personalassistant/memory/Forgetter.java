package com.agenticsystemdesign.personalassistant.memory;

import com.agenticsystemdesign.personalassistant.cell.Cell;
import com.agenticsystemdesign.personalassistant.memory.JdbcMemory.Fact;
import com.agenticsystemdesign.personalassistant.memory.MemoryWorkflow.ForgetResult;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Component 12, forget. Guarantee: <b>what the user asks to forget is gone from the profile (its history too), the
 * notes and the search index, and isn't learned again</b>.
 * <ul>
 *   <li>a profile fact the request names ({@link ForgetFilter#names}) loses every row of its key; a past value it
 *       names loses that row;</li>
 *   <li>a note goes if it matches the request in full text or its embedding is within the forget similarity: the
 *       tsvector and the embedding are columns of the note's row, so the index forgets with it;</li>
 *   <li>each removal leaves a tombstone (the key; the text and its embedding), plus one for the request itself, which
 *       the memory job checks before every write.</li>
 * </ul>
 * One transaction, run in the memory workflow's queue, so no job can read before it and write after it.
 */
record Forgetter(Cell cell, JdbcMemory memory, Embedder embedder, double similarity) {

    ForgetResult forget(String what) {
        float[] request = embedder.passage(what);
        return cell.tx().execute(status -> {
            List<String> removed = new ArrayList<>();
            List<Fact> facts = memory.facts();
            Map<String, String> keys = new LinkedHashMap<>();
            facts.stream().filter(f -> f.current() && ForgetFilter.names(what, f.key(), f.value()))
                    .forEach(f -> keys.put(f.key(), f.value()));
            keys.forEach((key, value) -> {
                memory.forgetKey(key, key + ": " + value);
                removed.add("profile: " + key);
            });
            for (Fact f : facts) {
                if (!f.current() && !keys.containsKey(f.key()) && ForgetFilter.names(what, f.key(), f.value())) {
                    memory.forgetFact(f.factId(), f.key() + ": " + f.value());
                    removed.add("profile history: " + f.key() + " = " + f.value());
                }
            }
            for (JdbcMemory.Note n : memory.notesMatching(what, request, similarity)) {
                memory.forgetNote(n.noteId());
                removed.add("note: " + n.title());
            }
            memory.tombstone(null, what, request);
            return new ForgetResult(removed);
        });
    }
}
