package com.agenticsystemdesign.dataanalystagent.web;

import com.agenticsystemdesign.dataanalystagent.run.Run;
import com.agenticsystemdesign.dataanalystagent.run.Runs;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** {@code GET /runs/{id}}: what a run used of its limits, and everything it did. */
@RestController
class RunController {

    private final Runs runs;

    RunController(Runs runs) {
        this.runs = runs;
    }

    @GetMapping("/runs/{id}")
    Run.Snapshot run(@PathVariable String id) {
        return runs.find(id).map(Run::snapshot)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "no run " + id));
    }
}
