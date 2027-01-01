package com.agenticsystemdesign.multiagentcoordination.web;

import com.agenticsystemdesign.multiagentcoordination.mill.Party;
import com.agenticsystemdesign.multiagentcoordination.plan.PlanReport;
import com.agenticsystemdesign.multiagentcoordination.plan.Plans;
import com.agenticsystemdesign.multiagentcoordination.plan.Version;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Tamsin's letters. Every POST is JSON-only, so a form on another page can't send one. */
@RestController
class PlanController {

    /** Her letter and her form: full hours, and pounds. */
    record Request(String letter, Integer guests, Integer opens, Integer ends, Integer budget, Version version) { }

    /** A later letter, and what changes on the form. */
    record Again(String text, Integer guests, Integer opens, Integer ends, Integer budget) { }

    record Started(String plan, String run) { }

    private static final String TEXT = MediaType.TEXT_PLAIN_VALUE + ";charset=UTF-8";

    private final Plans plans;

    PlanController(Plans plans) {
        this.plans = plans;
    }

    /** 202: it is being planned, and she may write again. */
    @PostMapping(path = "/plans", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    Started plan(@RequestBody Request asked) {
        String letter = checked(asked.letter(), "letter");
        if (asked.version() == null || asked.guests() == null || asked.opens() == null || asked.ends() == null
                || asked.budget() == null) {
            throw new IllegalArgumentException("letter, guests, opens, ends, budget and version are needed");
        }
        Plans.OnePlan plan = plans.start(asked.version(), letter,
                new Party(asked.guests(), asked.opens(), asked.ends(), asked.budget()));
        return new Started(plan.id(), plan.run().id());
    }

    @GetMapping(path = "/plans/{id}", produces = TEXT)
    String report(@PathVariable String id) {
        return PlanReport.of(find(id));
    }

    @PostMapping(path = "/plans/{id}/letters", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void writeAgain(@PathVariable String id, @RequestBody Again more) {
        plans.customerWrites(find(id), checked(more.text(), "text"), form -> new Party(
                or(more.guests(), form.guests()), or(more.opens(), form.opens()),
                or(more.ends(), form.ends()), or(more.budget(), form.budget())));
    }

    private static int or(Integer changed, int asItWas) {
        return changed == null ? asItWas : changed;
    }

    private static String checked(String text, String name) {
        if (text == null || text.isBlank() || text.length() > 1_500) {
            throw new IllegalArgumentException(name + " must have 1 to 1,500 characters");
        }
        return text;
    }

    private Plans.OnePlan find(String id) {
        return plans.find(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "no such plan"));
    }

    @ExceptionHandler
    ProblemDetail bad(IllegalArgumentException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }

    @ExceptionHandler
    ProblemDetail tooLate(IllegalStateException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage());
    }

    @ExceptionHandler
    ProblemDetail tooMany(Plans.TooManyException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, e.getMessage());
    }
}
