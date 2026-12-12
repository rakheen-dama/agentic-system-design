package com.agenticsystemdesign.agentsandharnesses.web;

import com.agenticsystemdesign.agentsandharnesses.Faults;
import com.agenticsystemdesign.agentsandharnesses.task.TaskStore;
import com.agenticsystemdesign.agentsandharnesses.task.Workspaces;
import com.agenticsystemdesign.agentsandharnesses.sandbox.Sandbox;
import java.time.Duration;
import com.agenticsystemdesign.agentsandharnesses.worker.WorkerPool;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Demo controls: inject faults, change a workspace behind the agent's back, run the reaper now. */
@RestController
public class AdminController {

    private final Faults faults;
    private final Workspaces workspaces;
    private final TaskStore tasks;
    private final WorkerPool pool;
    private final Sandbox sandbox;

    public AdminController(Faults faults, Workspaces workspaces, TaskStore tasks, WorkerPool pool, Sandbox sandbox) {
        this.sandbox = sandbox;
        this.faults = faults;
        this.workspaces = workspaces;
        this.tasks = tasks;
        this.pool = pool;
    }

    @PostMapping("/admin/faults")
    public Faults.Settings faults(@RequestBody Faults.Settings settings) {
        faults.apply(settings);
        return settings;
    }

    @DeleteMapping("/admin/faults")
    public Map<String, String> clearFaults() {
        faults.reset();
        return Map.of("faults", "off");
    }

    /**
     * A teammate edits a file in the task's workspace while the proposal waits: the approved diff is now stale. The
     * write runs in a sandbox container, like everything else that touches the workspace after the agent's code has
     * run there: a symlink the code planted can't lead out of the container (a host-side check-then-write could be
     * raced by a swap; found by review).
     */
    @PostMapping("/admin/tasks/{id}/teammate-edit")
    public Map<String, Object> teammateEdit(@PathVariable String id) {
        tasks.get(id);
        var r = sandbox.run(workspaces.dirs(id).workspace(),
                List.of("sh", "-c", "echo '// reviewed by a teammate' >> src/shop/Checkout.java"),
                Duration.ofSeconds(30), id);
        return Map.of("changed", r.passed() ? "src/shop/Checkout.java" : "nothing", "output", r.output().strip());
    }

    @PostMapping("/admin/reaper")
    public List<String> reap() {
        return pool.reapNow();
    }
}
