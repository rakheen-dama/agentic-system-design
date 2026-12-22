package com.agenticsystemdesign.humanintheloop.web;

import com.agenticsystemdesign.humanintheloop.action.Order;
import com.agenticsystemdesign.humanintheloop.box.DeskRecords;
import com.agenticsystemdesign.humanintheloop.box.DeskRecords.RunRow;
import com.agenticsystemdesign.humanintheloop.box.DeskRecords.VersionRow;
import com.agenticsystemdesign.humanintheloop.box.Theatre;
import com.agenticsystemdesign.humanintheloop.desk.DeskRequest;
import com.agenticsystemdesign.humanintheloop.desk.DeskWorkflow;
import com.agenticsystemdesign.humanintheloop.policy.Mode;
import com.agenticsystemdesign.humanintheloop.report.FatigueReport;
import com.agenticsystemdesign.humanintheloop.run.TraceEvent;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowNotFoundException;
import io.temporal.client.WorkflowOptions;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Messages in, and everything there is to read about a run. Nobody can decide anything here. */
@RestController
class DeskController {

    private static final int MAX_MESSAGE = 2_000;

    /** @param policy "by-risk" (the pattern, and the default), or one of the baselines "act-all" and "ask-all" */
    record Incoming(String orderId, String message, String policy, Long expirySeconds) { }

    record Accepted(String runId) { }

    record RunView(String runId, String status, List<VersionRow> proposals, String reply, int calls, double costUsd,
                   List<TraceEvent> events) { }

    private final DeskRecords records;
    private final Theatre theatre;
    private final WorkflowClient client;
    private final People.Desk desk;

    DeskController(DeskRecords records, Theatre theatre, WorkflowClient client, People.Desk desk) {
        this.records = records;
        this.theatre = theatre;
        this.client = client;
        this.desk = desk;
    }

    @PostMapping(path = "/messages", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    Accepted message(@RequestBody Incoming in) {
        require(in.message() != null && !in.message().isBlank() && in.message().length() <= MAX_MESSAGE,
                "message must have 1 to " + MAX_MESSAGE + " characters");
        require(in.expirySeconds() == null || in.expirySeconds() > 0, "expirySeconds must be above 0");
        Order order = theatre.order(in.orderId()).orElseThrow(() -> bad("there is no order " + in.orderId()));
        Mode mode = Arrays.stream(Mode.values()).filter(m -> in.policy() == null ? m == Mode.BY_RISK
                        : m.name().toLowerCase(Locale.ROOT).replace('_', '-').equals(in.policy())).findFirst()
                .orElseThrow(() -> bad("policy must be act-all, ask-all or by-risk"));
        long expiry = in.expirySeconds() == null ? desk.expiry().toSeconds()
                : Math.min(in.expirySeconds(), desk.expiry().toSeconds());

        String runId = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        records.start(runId, order.id(), in.message(), mode);
        DeskWorkflow workflow = client.newWorkflowStub(DeskWorkflow.class, WorkflowOptions.newBuilder()
                .setTaskQueue(DeskWorkflow.TASK_QUEUE).setWorkflowId(runId).build());
        try {
            WorkflowClient.start(workflow::run, new DeskRequest(runId, order, in.message(), expiry));
        } catch (RuntimeException e) {
            startFailed(runId);
            throw e;
        }
        return new Accepted(runId);
    }

    /** A failed start may still have started the run, if only its answer was lost: STOPPED only if there is none. */
    void startFailed(String runId) {
        try {
            client.newUntypedWorkflowStub(runId).describe();
        } catch (WorkflowNotFoundException e) {
            records.finish(runId, false, "the run couldn't be started");
        } catch (RuntimeException e) {
            // Temporal can't say either: the row stays RUNNING, which is what an unknown outcome looks like here
        }
    }

    @GetMapping("/runs/{id}")
    RunView run(@PathVariable String id) {
        RunRow run = records.run(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        List<VersionRow> versions = records.proposals(id);
        boolean waits = run.status().equals("RUNNING") && versions.stream().anyMatch(VersionRow::waits);
        return new RunView(id, waits ? "WAITING" : run.status(), versions, run.reply(), run.calls(), run.costUsd(),
                records.events(id));
    }

    @GetMapping("/orders/{id}")
    Order order(@PathVariable String id) {
        return theatre.order(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    @GetMapping("/report")
    FatigueReport report() {
        return FatigueReport.ofTheWrittenShift();
    }

    @PostMapping(path = "/demo/reset", consumes = MediaType.APPLICATION_JSON_VALUE)
    void reset() {
        theatre.reset();
    }

    private static void require(boolean holds, String otherwise) {
        if (!holds) {
            throw bad(otherwise);
        }
    }

    private static ResponseStatusException bad(String sentence) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, sentence);
    }
}
