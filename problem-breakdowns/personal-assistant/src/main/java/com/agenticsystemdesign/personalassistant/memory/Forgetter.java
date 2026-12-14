package com.agenticsystemdesign.personalassistant.memory;

import com.agenticsystemdesign.personalassistant.cell.Cell;
import com.agenticsystemdesign.personalassistant.memory.Memory.Fact;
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
 *   <li>each removal leaves a tombstone (the key and the embedding; never the text), plus one for the request itself, which
 *       the memory job checks before every write.</li>
 * </ul>
 * One transaction, under the lock the memory job also takes for its writes (re-reading the tombstones under it), so a
 * job that read before a forget, even an attempt that outlived its timeout, can't write the forgotten fact after it.
 */
record Forgetter(Cell cell, Memory memory, Embedder embedder, double similarity) {

    ForgetResult forget(String what) {
        float[] request = embedder.passage(what);
        return cell.tx().execute(status -> {
            memory.lockForWrites(); // the memory job takes it too, and re-reads the tombstones under it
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
            for (Memory.Note n : memory.notesMatching(what, request, similarity)) {
                memory.forgetNote(n.noteId());
                removed.add("note: " + n.title());
            }
            memory.tombstone(null, request);
            return new ForgetResult(removed);
        });
    }
}
