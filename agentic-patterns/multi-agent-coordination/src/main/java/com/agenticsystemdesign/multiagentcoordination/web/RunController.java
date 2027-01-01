package com.agenticsystemdesign.multiagentcoordination.web;

import com.agenticsystemdesign.multiagentcoordination.run.Run;
import com.agenticsystemdesign.multiagentcoordination.run.Runs;
import com.agenticsystemdesign.multiagentcoordination.run.TraceEvent;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** {@code GET /runs/{id}}: what a run used of its limits, and everything it did. */
@RestController
class RunController {

    record RunView(String id, Run.Totals totals, List<TraceEvent> trace) { }

    private final Runs runs;

    RunController(Runs runs) {
        this.runs = runs;
    }

    @GetMapping("/runs/{id}")
    RunView run(@PathVariable String id) {
        Run.Snapshot now = runs.find(id).map(Run::snapshot)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "no run " + id));
        return new RunView(id, now.totals(), now.trace());
    }
}
