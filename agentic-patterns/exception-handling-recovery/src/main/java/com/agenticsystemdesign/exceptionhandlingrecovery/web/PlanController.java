package com.agenticsystemdesign.exceptionhandlingrecovery.web;

import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Answer;
import com.agenticsystemdesign.exceptionhandlingrecovery.booking.PlanRequest;
import com.agenticsystemdesign.exceptionhandlingrecovery.gateway.ModelException;
import com.agenticsystemdesign.exceptionhandlingrecovery.naive.NaiveOrganiser;
import com.agenticsystemdesign.exceptionhandlingrecovery.plan.PlanView;
import com.agenticsystemdesign.exceptionhandlingrecovery.plan.PlanWorkflow;
import com.agenticsystemdesign.exceptionhandlingrecovery.plan.PlanWorkflow.PlanInput;
import com.agenticsystemdesign.exceptionhandlingrecovery.plan.Spend;
import com.agenticsystemdesign.exceptionhandlingrecovery.run.LimitException;
import com.agenticsystemdesign.exceptionhandlingrecovery.run.Run;
import com.agenticsystemdesign.exceptionhandlingrecovery.run.Runs;
import com.agenticsystemdesign.exceptionhandlingrecovery.supplier.Faults;
import com.agenticsystemdesign.exceptionhandlingrecovery.supplier.Faults.Operation;
import com.agenticsystemdesign.exceptionhandlingrecovery.supplier.SupplierBook;
import io.temporal.api.enums.v1.WorkflowExecutionStatus;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowNotFoundException;
import io.temporal.client.WorkflowOptions;
import io.temporal.client.WorkflowServiceException;
import io.temporal.client.WorkflowStub;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Plans, the agent without the pattern, and the suppliers' side of the story. No sign-in: a laptop gap. */
@RestController
class PlanController {

    private static final int MAX_WISHES = 1_000;

    record Started(String id) { }

    record NaiveReply(String runId, String reply, int modelCalls, double costUsd) { }

    /** @param requests how often a booking with this key has reached the supplier since the app started */
    record Fate(String key, String supplier, String reference, String fate, String text, int requests) { }

    /** @param standing what is really booked, whatever anybody was told */
    record SuppliersView(List<String> standing, List<Fate> keys) { }

    private final WorkflowClient temporal;
    private final NaiveOrganiser naive;
    private final Runs runs;
    private final SupplierBook book;
    private final Faults faults;
    private final Spend.Limits limits;

    PlanController(WorkflowClient temporal, NaiveOrganiser naive, Runs runs, SupplierBook book, Faults faults,
                   @Value("${agent.budget-usd}") double planUsd, @Value("${agent.max-steps}") int planCalls,
                   @Value("${plan.turn-budget-usd}") double turnUsd, @Value("${plan.turn-calls}") int turnCalls) {
        this.temporal = temporal;
        this.naive = naive;
        this.runs = runs;
        this.book = book;
        this.faults = faults;
        this.limits = new Spend.Limits(planUsd, planCalls, turnUsd, turnCalls);
    }

    @PostMapping("/plans")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Started start(@RequestBody PlanRequest request) {
        check(request);
        String id = "plan-" + UUID.randomUUID(); // the whole id: every supplier key starts with it
        PlanWorkflow plan = temporal.newWorkflowStub(PlanWorkflow.class, WorkflowOptions.newBuilder()
                .setWorkflowId(id).setTaskQueue(PlanWorkflow.TASK_QUEUE).build());
        try {
            WorkflowClient.start(plan::organise, new PlanInput(request, limits));
        } catch (WorkflowServiceException e) { // our own lost answer: it may have started
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "no confirmation that the plan has started; look for " + id);
        }
        return new Started(id);
    }

    @GetMapping("/plans/{id}")
    PlanView plan(@PathVariable String id) {
        return temporal.newWorkflowStub(PlanWorkflow.class, id).view();
    }

    /** Asks the plan to stop. What came of that is in its report. */
    @DeleteMapping("/plans/{id}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void callOff(@PathVariable String id) {
        WorkflowStub plan = temporal.newUntypedWorkflowStub(id);
        if (plan.describe().getStatus() != WorkflowExecutionStatus.WORKFLOW_EXECUTION_STATUS_RUNNING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "plan " + id + " is closed");
        }
        plan.cancel();
    }

    @PostMapping("/naive")
    NaiveReply naive(@RequestBody PlanRequest request) {
        check(request);
        Run run = runs.start();
        String reply = naive.organise(run, request);
        return new NaiveReply(run.id(), reply, run.totals().calls(), run.totals().costUsd());
    }

    @GetMapping("/suppliers")
    SuppliersView suppliers() {
        List<SupplierBook.Line> fates = book.fates(); // read once, so that both lists show the same moment
        return new SuppliersView(
                fates.stream().filter(line -> line.fate() == Answer.Fate.BOOKED)
                        .map(line -> line.supplier() + " " + line.reference()).toList(),
                fates.stream().map(line -> new Fate(line.key(), line.supplier(), line.reference(),
                        line.fate().name(), line.text(), faults.requests(Operation.BOOK, line.key()))).toList());
    }

    @PostMapping("/demo/faults")
    void arm(@RequestBody Faults.Fault fault) {
        faults.arm(fault);
    }

    /**
     * Takes no body, so a form on another page could post it without a preflight. JSON only: a page can't send that
     * across sites without one. (The POSTs with a body are JSON-only already: their converter refuses anything else.)
     */
    @PostMapping(path = "/demo/reset", consumes = MediaType.APPLICATION_JSON_VALUE)
    void reset() {
        faults.clear();
        book.reset();
    }

    private static void check(PlanRequest request) {
        if (request.day() == null || request.people() < 1 || request.people() > 200 || request.wishes() == null
                || request.wishes().isBlank() || request.wishes().length() > MAX_WISHES) {
            throw new IllegalArgumentException("a plan needs a day, 1 to 200 people and wishes of 1 to " + MAX_WISHES
                    + " characters");
        }
    }

    @ExceptionHandler
    ProblemDetail badRequest(IllegalArgumentException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }

    @ExceptionHandler
    ProblemDetail unknownPlan(WorkflowNotFoundException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "no such open plan");
    }

    /** Only the agent without the pattern gets here: it needs the model to say anything at all. */
    @ExceptionHandler({ModelException.class, LimitException.class})
    ProblemDetail noReply() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "the model wrote no reply");
    }
}
