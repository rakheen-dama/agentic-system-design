package com.agenticsystemdesign.rag.retrieve;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * Query vectors, keyed by (embedding model, exact search text). A vector depends on nothing else, so it can be
 * reused for anyone, forever. Results are never cached: they depend on who asks, their groups now and which
 * builds are live now, so every question searches again with the cached vector. A different model id never
 * matches, so vectors from two models are never compared.
 * <p>In memory and bounded (least recently used out); production would put it in Redis with the same key.
 */
@Component
public class QueryVectorCache {

    static final int MAX_ENTRIES = 10_000;

    private final Map<Key, float[]> entries = Collections.synchronizedMap(new LinkedHashMap<>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Key, float[]> eldest) {
            return size() > MAX_ENTRIES;
        }
    });

    public Optional<float[]> get(String modelId, String searchText) {
        return Optional.ofNullable(entries.get(new Key(modelId, searchText))).map(float[]::clone);
    }

    public void put(String modelId, String searchText, float[] vector) {
        entries.put(new Key(modelId, searchText), vector.clone());
    }

    private record Key(String modelId, String searchText) { }
}
