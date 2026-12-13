package com.agenticsystemdesign.agentsandharnesses.trace;

import com.agenticsystemdesign.agentsandharnesses.contracts.Trace;
import com.agenticsystemdesign.agentsandharnesses.contracts.TraceEvent;
import com.agenticsystemdesign.agentsandharnesses.web.Identity;
import com.agenticsystemdesign.agentsandharnesses.web.RunAccess;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /runs/{id}/trace}: every metered call of a run (each try: tokens, cached tokens, cost, latency) and the
 * totals with its subagents'. For the run's requester or a maintainer ({@link RunAccess}). A subagent's id shows its
 * own calls.
 */
@RestController
class TraceController {

    record RunTrace(String runId, Metering.Totals totals, List<TraceEvent> calls) { }

    private final Trace trace;
    private final Metering metering;
    private final RunAccess access;

    TraceController(Trace trace, Metering metering, RunAccess access) {
        this.trace = trace;
        this.metering = metering;
        this.access = access;
    }

    @GetMapping("/runs/{id}/trace")
    RunTrace trace(@RequestHeader(name = Identity.HEADER, required = false) String user, @PathVariable String id) {
        access.check(user, id);
        return new RunTrace(id, metering.totals(id), trace.events(id));
    }
}
