package com.agenticsystemdesign.exceptionhandlingrecovery.web;

import com.agenticsystemdesign.exceptionhandlingrecovery.run.Run;
import com.agenticsystemdesign.exceptionhandlingrecovery.run.Runs;
import com.agenticsystemdesign.exceptionhandlingrecovery.run.TraceEvent;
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
        return runs.find(id).map(run -> new RunView(run.id(), run.totals(), run.trace()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "no run " + id));
    }
}
