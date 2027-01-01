package com.agenticsystemdesign.multiagentcoordination.run;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Starts runs under the configured caps, and remembers the last {@value #KEPT} so their traces can be read. */
public final class Runs {

    private static final int KEPT = 200;

    private final double budgetUsd;
    private final int maxSteps;
    private final Map<String, Run> recent = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Run> eldest) {
            return size() > KEPT;
        }
    };

    /** @throws IllegalArgumentException unless both caps are finite and above zero */
    public Runs(double budgetUsd, int maxSteps) {
        this.budgetUsd = Run.positive("budgetUsd", budgetUsd);
        this.maxSteps = Run.positive("maxSteps", maxSteps);
    }

    public Run start() {
        Run run = new Run("run-" + UUID.randomUUID(), budgetUsd, maxSteps);
        synchronized (recent) {
            recent.put(run.id(), run);
        }
        return run;
    }

    public Optional<Run> find(String id) {
        synchronized (recent) {
            return Optional.ofNullable(recent.get(id));
        }
    }
}
