package com.agenticsystemdesign.supportagent.trace;

import com.agenticsystemdesign.supportagent.cases.CaseStore;
import java.util.List;
import java.util.NoSuchElementException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The trace in the rep console (role REP): {@code /rep/cases/{id}/trace} and {@code /rep/traces/top}. */
@RestController
class TraceEndpoints {

    private final TraceReport report;
    private final CaseStore cases;

    TraceEndpoints(TraceReport report, CaseStore cases) {
        this.report = report;
        this.cases = cases;
    }

    @GetMapping("/rep/cases/{caseId}/trace")
    TraceReport.CaseTrace forCase(@PathVariable String caseId) {
        cases.find(caseId).orElseThrow(() -> new NoSuchElementException("no case " + caseId));
        return report.forCase(caseId);
    }

    @GetMapping("/rep/traces/top")
    List<TraceReport.CaseUsage> top(@RequestParam(defaultValue = "10") int limit) {
        return report.top(Math.clamp(limit, 1, 100));
    }
}
