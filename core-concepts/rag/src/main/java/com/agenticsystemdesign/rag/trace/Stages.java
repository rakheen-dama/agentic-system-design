package com.agenticsystemdesign.rag.trace;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;

/**
 * Where one question's time went, stage by stage (rewrite, embed, keyword, vector, fuse, rerank, select,
 * generate...). Safe to use from the two searches running in parallel.
 */
public final class Stages {

    private final List<Stage> stages = new CopyOnWriteArrayList<>();

    public <T> T time(String name, Supplier<T> work) {
        long start = System.nanoTime();
        try {
            return work.get();
        } finally {
            record(name, (System.nanoTime() - start) / 1_000_000, Map.of());
        }
    }

    public void time(String name, Runnable work) {
        time(name, () -> {
            work.run();
            return null;
        });
    }

    public void record(String name, long millis, Map<String, Object> detail) {
        stages.add(new Stage(name, millis, new LinkedHashMap<>(detail)));
    }

    /** Adds a detail to the latest stage with this name (e.g. how many candidates the keyword search found). */
    public void note(String name, String key, Object value) {
        for (int i = stages.size() - 1; i >= 0; i--) {
            if (stages.get(i).name().equals(name)) {
                stages.get(i).detail().put(key, value);
                return;
            }
        }
        record(name, 0, Map.of(key, value));
    }

    public List<Stage> list() {
        return List.copyOf(stages);
    }

    public long totalMillis() {
        return stages.stream().mapToLong(Stage::millis).sum();
    }

    /** @param detail what the stage found or decided; small values only (counts, ids, the rewritten query) */
    public record Stage(String name, long millis, Map<String, Object> detail) { }
}
