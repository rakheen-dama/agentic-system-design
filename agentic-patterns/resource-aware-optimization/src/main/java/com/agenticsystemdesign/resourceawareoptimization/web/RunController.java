package com.agenticsystemdesign.resourceawareoptimization.web;

import com.agenticsystemdesign.resourceawareoptimization.run.Run;
import com.agenticsystemdesign.resourceawareoptimization.run.Runs;
import com.agenticsystemdesign.resourceawareoptimization.run.TraceEvent;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** {@code GET /runs/{id}}: what a run used of its limits, and everything it did. */
@RestController
class RunController {

    /** @param dollars whose dollars the totals are; each model call in the trace names its own */
    record RunView(String id, String dollars, Run.Totals totals, List<TraceEvent> trace) { }

    private static final String DOLLARS = "shadow for the local model, billed for Claude; the totals add both";

    private final Runs runs;

    RunController(Runs runs) {
        this.runs = runs;
    }

    @GetMapping("/runs/{id}")
    RunView run(@PathVariable String id) {
        return runs.find(id).map(run -> new RunView(run.id(), DOLLARS, run.totals(), run.trace()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "no run " + id));
    }
}
