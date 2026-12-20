package com.agenticsystemdesign.planning.web;

import com.agenticsystemdesign.planning.blind.BlindRunner;
import com.agenticsystemdesign.planning.desk.Desk;
import com.agenticsystemdesign.planning.desk.JobView;
import com.agenticsystemdesign.planning.desk.Tick;
import com.agenticsystemdesign.planning.factory.Factory;
import com.agenticsystemdesign.planning.plan.Step;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** The quality desk over HTTP. There is no background worker: {@code POST /desk/work} is what makes it work. */
@RestController
class DeskController {

    private static final int MAX_REQUEST_CHARS = 1_000;
    private static final int MAX_SUPPLIED_STEPS = 20;
    private static final int MAX_TICKS = 100;
    private static final int MAX_FIELD_CHARS = 40;

    /** @param plan a first plan to check instead of asking the model for one; may be left out */
    record JobRequest(String request, List<Step> plan, Double budgetUsd) { }

    record BlindRequest(List<Step> plan) { }

    private final Desk desk;
    private final BlindRunner blindRunner;
    private final Factory factory;

    DeskController(Desk desk, BlindRunner blindRunner, Factory factory) {
        this.desk = desk;
        this.blindRunner = blindRunner;
        this.factory = factory;
    }

    @PostMapping("/jobs")
    JobView submit(@RequestBody JobRequest job) {
        if (job.request() == null || job.request().isBlank() || job.request().length() > MAX_REQUEST_CHARS) {
            throw badRequest("request must have 1 to " + MAX_REQUEST_CHARS + " characters");
        }
        if (job.plan() != null) {
            checkSize(job.plan());
        }
        try {
            return desk.submit(job.request(), job.plan(), job.budgetUsd());
        } catch (IllegalArgumentException e) { // a budget that isn't a finite number above 0
            throw badRequest(e.getMessage());
        }
    }

    /** Works until nothing is open, or for this many ticks. */
    @PostMapping("/desk/work")
    List<Tick> work(@RequestParam(defaultValue = "40") int ticks) {
        if (ticks < 1 || ticks > MAX_TICKS) {
            throw badRequest("ticks must be 1 to " + MAX_TICKS);
        }
        return IntStream.range(0, ticks).mapToObj(i -> desk.tick()).takeWhile(Optional::isPresent)
                .map(Optional::orElseThrow).toList();
    }

    @GetMapping("/jobs/{id}")
    JobView job(@PathVariable String id) {
        return desk.find(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "no job " + id));
    }

    /** The side without the pattern. It takes the plan from the caller, so both sides can be given the same one. */
    @PostMapping("/blind")
    List<BlindRunner.Line> blind(@RequestBody BlindRequest request) {
        if (request.plan() == null) {
            throw badRequest("plan is missing");
        }
        checkSize(request.plan());
        return blindRunner.run(request.plan());
    }

    @GetMapping("/factory")
    Factory.View factory() {
        return factory.view(); // one lock for both halves, or a step in between could make them disagree
    }

    /** Puts the factory back to its first day. Jobs stay, with what they did. */
    @PostMapping("/demo/reset")
    Factory.View reset() {
        factory.reset();
        return factory();
    }

    private static void checkSize(List<Step> plan) {
        if (plan.size() > MAX_SUPPLIED_STEPS || plan.contains(null)) {
            throw badRequest("a plan is a list of at most " + MAX_SUPPLIED_STEPS + " steps");
        }
        // Each field goes into the problems the model reads, and into the trace: none may be long.
        if (plan.stream().flatMap(step -> Stream.concat(Stream.of(step.id(), step.tool(), step.batch(), step.expect()),
                step.after().stream())).anyMatch(field -> field.length() > MAX_FIELD_CHARS)) {
            throw badRequest("every field of a step has at most " + MAX_FIELD_CHARS + " characters");
        }
    }

    private static ResponseStatusException badRequest(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }
}
