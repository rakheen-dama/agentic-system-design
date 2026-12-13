package com.agenticsystemdesign.evals.online;

import java.util.Map;
import java.util.NoSuchElementException;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Running experiments. {@code POST /online/experiments {baseline, candidate, candidatePct, shadow?}} starts one
 * (and stops the one before); {@code PATCH /online/experiments/{id} {candidatePct}} changes the share for
 * customers not yet assigned; {@code POST /online/experiments/{id}/stop}; {@code GET /online/experiments/{id}/metrics}.
 */
@RestController
class OnlineController {

    private final Experiments experiments;
    private final OnlineMetrics metrics;

    OnlineController(Experiments experiments, OnlineMetrics metrics) {
        this.experiments = experiments;
        this.metrics = metrics;
    }

    record StartRequest(String baseline, String candidate, Integer candidatePct, String shadow) { }

    record PctRequest(Integer candidatePct) { }

    /** An experiment as shown: version ids, not prompt texts. */
    record ExperimentView(String experimentId, String baseline, String candidate, int candidatePct, String shadow,
                          boolean active) {

        static ExperimentView of(Experiments.Experiment e) {
            return new ExperimentView(e.experimentId(), e.baseline().id(), e.candidate().id(), e.candidatePct(),
                    e.shadow() == null ? null : e.shadow().id(), e.active());
        }
    }

    @PostMapping("/online/experiments")
    @ResponseStatus(HttpStatus.CREATED)
    ExperimentView start(@RequestBody StartRequest r) {
        if (r.baseline() == null || r.candidate() == null || r.candidatePct() == null) {
            throw new IllegalArgumentException("baseline, candidate and candidatePct are required");
        }
        return ExperimentView.of(experiments.start(r.baseline(), r.candidate(), r.candidatePct(), r.shadow()));
    }

    @PatchMapping("/online/experiments/{id}")
    ExperimentView setPct(@PathVariable String id, @RequestBody PctRequest r) {
        if (r.candidatePct() == null) {
            throw new IllegalArgumentException("candidatePct is required");
        }
        return ExperimentView.of(experiments.setCandidatePct(id, r.candidatePct()));
    }

    @PostMapping("/online/experiments/{id}/stop")
    ExperimentView stop(@PathVariable String id) {
        experiments.stop(id);
        return ExperimentView.of(experiments.get(id).orElseThrow(() -> new NoSuchElementException("no experiment "
                + id)));
    }

    @GetMapping("/online/experiments/{id}/metrics")
    OnlineMetrics.Metrics metrics(@PathVariable String id) {
        return metrics.of(id);
    }

    @ExceptionHandler(NoSuchElementException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    Map<String, String> notFound(NoSuchElementException e) {
        return Map.of("error", e.getMessage());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    Map<String, String> badRequest(IllegalArgumentException e) {
        return Map.of("error", e.getMessage());
    }
}
