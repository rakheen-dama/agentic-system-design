package com.agenticsystemdesign.personalassistant.memory;

import com.agenticsystemdesign.personalassistant.AgentProperties;
import com.agenticsystemdesign.personalassistant.cell.Cell;
import com.agenticsystemdesign.personalassistant.cell.CellComponent;
import com.agenticsystemdesign.personalassistant.memory.MemoryWorkflow.ForgetResult;
import com.agenticsystemdesign.personalassistant.task.TaskStores;
import com.agenticsystemdesign.personalassistant.world.WorldClock;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Plumbing: the memory workflow type, and its activities built from each cell (that user's database only). */
@Component
class MemoryComponent implements CellComponent {

    /** The activities of one cell. */
    record CellActivities(MemoryJob job, Forgetter forgetter) implements MemoryActivities {

        @Override
        public JobResult review(String taskId, int run) {
            return job.review(taskId, run);
        }

        @Override
        public ForgetResult forget(String what) {
            return forgetter.forget(what);
        }
    }

    private final MemoryStore store;
    private final TaskStores tasks;
    private final MemoryReviewer reviewer;
    private final Embedder embedder;
    private final WorldClock clock;
    private final JsonMapper json;
    private final AgentProperties.MemorySettings settings;

    MemoryComponent(MemoryStore store, TaskStores tasks, MemoryReviewer reviewer, Embedder embedder,
                    WorldClock clock, JsonMapper json, AgentProperties properties) {
        this.store = store;
        this.tasks = tasks;
        this.reviewer = reviewer;
        this.embedder = embedder;
        this.clock = clock;
        this.json = json;
        this.settings = properties.memory();
    }

    @Override
    public List<Class<?>> workflowTypes() {
        return List.of(MemoryWorkflowImpl.class);
    }

    @Override
    public List<Object> activitiesFor(Cell cell) {
        JdbcMemory memory = store.of(cell);
        var job = new MemoryJob(cell, memory, tasks.of(cell), reviewer, embedder,
                new ProfileRules(settings.profileTokens()), settings.forgetSimilarity(), clock, json);
        return List.of(new CellActivities(job, new Forgetter(cell, memory, embedder, settings.forgetSimilarity())));
    }
}
