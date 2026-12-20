package com.agenticsystemdesign.reflection.run;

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
        return start(null, null);
    }

    /**
     * A run with limits of its own. They can only lower the configured caps: a higher value is capped to them, and
     * null means the cap itself.
     *
     * @throws IllegalArgumentException for a limit that isn't finite and above zero
     */
    public Run start(Double budgetUsd, Integer maxSteps) {
        double budget = budgetUsd == null ? this.budgetUsd
                : Math.min(Run.positive("budgetUsd", budgetUsd), this.budgetUsd);
        int steps = maxSteps == null ? this.maxSteps : Math.min(Run.positive("maxSteps", maxSteps), this.maxSteps);
        Run run = new Run("run-" + UUID.randomUUID().toString().substring(0, 8), budget, steps);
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
