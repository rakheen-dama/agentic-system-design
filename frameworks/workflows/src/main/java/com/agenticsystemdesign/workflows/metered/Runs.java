package com.agenticsystemdesign.workflows.metered;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Starts runs, and remembers the last {@value #KEPT}, so that their calls can be read. */
@Component
public final class Runs {

    private static final int KEPT = 200;

    private final AgentProperties.Limits limits;
    private final Map<String, Run> recent = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Run> eldest) {
            return size() > KEPT;
        }
    };

    public Runs(AgentProperties agent) {
        this.limits = agent.run();
    }

    public synchronized Run start() {
        Run run = new Run("run-" + UUID.randomUUID(), limits);
        recent.put(run.id(), run);
        return run;
    }

    public synchronized Optional<Run> find(String id) {
        return Optional.ofNullable(recent.get(id));
    }
}
