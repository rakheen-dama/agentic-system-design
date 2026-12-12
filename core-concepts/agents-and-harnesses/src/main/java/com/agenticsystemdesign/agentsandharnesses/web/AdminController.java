package com.agenticsystemdesign.agentsandharnesses.web;

import com.agenticsystemdesign.agentsandharnesses.Faults;
import com.agenticsystemdesign.agentsandharnesses.task.TaskStore;
import com.agenticsystemdesign.agentsandharnesses.task.Workspaces;
import com.agenticsystemdesign.agentsandharnesses.tools.WorkspacePaths;
import com.agenticsystemdesign.agentsandharnesses.worker.WorkerPool;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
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

    public AdminController(Faults faults, Workspaces workspaces, TaskStore tasks, WorkerPool pool) {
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

    /** A teammate edits a file in the task's workspace while the proposal waits: the approved diff is now stale. */
    @PostMapping("/admin/tasks/{id}/teammate-edit")
    public Map<String, String> teammateEdit(@PathVariable String id) throws IOException {
        tasks.get(id);
        // Through the path guard: code the agent ran may have replaced the file with a link out of the workspace.
        var file = WorkspacePaths.resolveInside(workspaces.dirs(id).workspace(), "src/shop/Checkout.java");
        Files.writeString(file, "// reviewed by a teammate\n", StandardOpenOption.APPEND);
        return Map.of("changed", "src/shop/Checkout.java");
    }

    @PostMapping("/admin/reaper")
    public List<String> reap() {
        return pool.reapNow();
    }
}
