package com.agenticsystemdesign.evals.component;

import java.util.Arrays;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /evals/components/retrieval?k=1,2,3}: policy search on its own, precision and recall at k.
 * {@code POST /evals/runs/{id}/attribution?version=}: each failing tuning trial, retrieval miss or generation.
 */
@RestController
class ComponentController {

    private final ComponentEvals evals;

    ComponentController(ComponentEvals evals) {
        this.evals = evals;
    }

    @GetMapping("/evals/components/retrieval")
    ComponentEvals.RetrievalReport retrieval(@RequestParam(defaultValue = "1,2,3") String k) {
        List<Integer> ks = Arrays.stream(k.split(",")).map(String::trim).map(Integer::valueOf).toList();
        return evals.retrieval(ks);
    }

    @PostMapping("/evals/runs/{runId}/attribution")
    ComponentEvals.AttributionReport attribution(@PathVariable String runId, @RequestParam String version) {
        return evals.attribute(runId, version);
    }
}
