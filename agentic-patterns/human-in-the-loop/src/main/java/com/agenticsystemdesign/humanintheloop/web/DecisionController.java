package com.agenticsystemdesign.humanintheloop.web;

import com.agenticsystemdesign.humanintheloop.action.TheatreActions;
import com.agenticsystemdesign.humanintheloop.box.Assessor;
import com.agenticsystemdesign.humanintheloop.box.DeskRecords;
import com.agenticsystemdesign.humanintheloop.box.DeskRecords.VersionRow;
import com.agenticsystemdesign.humanintheloop.box.Theatre;
import com.agenticsystemdesign.humanintheloop.card.Card;
import com.agenticsystemdesign.humanintheloop.card.CardText;
import com.agenticsystemdesign.humanintheloop.card.Decision;
import com.agenticsystemdesign.humanintheloop.card.Decision.Kind;
import com.agenticsystemdesign.humanintheloop.card.Person;
import com.agenticsystemdesign.humanintheloop.card.Proposal;
import com.agenticsystemdesign.humanintheloop.desk.DeskWorkflow;
import com.agenticsystemdesign.humanintheloop.policy.Level;
import com.agenticsystemdesign.humanintheloop.policy.Role;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowNotFoundException;
import io.temporal.client.WorkflowUpdateException;
import io.temporal.failure.ApplicationFailure;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * A person's way in. It works out who is asking and what their edit would mean, and passes the decision on. Whether it
 * counts is said by the card, in the workflow: anything read here may have changed by the time it gets there.
 */
@RestController
class DecisionController {

    /** @param changes new values for the parameters the card names; only for an EDIT */
    record Body(Integer version, Kind decision, Map<String, String> changes, String reason) { }

    record Decided(String next) { }

    /** An open card. A decision has to name its {@code proposalId} and its {@code version}. */
    record CardView(String proposalId, int version, String runId, Role asks, String text) { }

    private final People people;
    private final DeskRecords records;
    private final Assessor assessor;
    private final Theatre theatre;
    private final WorkflowClient client;

    DecisionController(People people, DeskRecords records, Assessor assessor, Theatre theatre,
                       WorkflowClient client) {
        this.people = people;
        this.records = records;
        this.assessor = assessor;
        this.theatre = theatre;
        this.client = client;
    }

    @GetMapping("/cards")
    List<CardView> cards(@RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        people.from(authorization);
        return records.openCards().stream().map(v -> view(v.proposal(), v.expiresAt().toEpochMilli())).toList();
    }

    @PostMapping(path = "/cards/{proposalId}/decision", consumes = MediaType.APPLICATION_JSON_VALUE)
    Decided decide(@RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                   @PathVariable String proposalId, @RequestBody Body body) {
        Person person = people.from(authorization);
        String reason = checked(body);
        VersionRow named = records.proposal(proposalId, body.version())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "there is no such card"));
        Proposal edited = body.decision() == Kind.EDIT ? edit(named, body.changes(), person, reason) : null;
        send(named, new Decision(proposalId, body.version(), body.decision(), person, reason, edited));
        return new Decided(edited != null && edited.asks()
                ? "version " + edited.version() + " waits for a " + edited.verdict().role()
                : body.decision() == Kind.REJECT ? "nothing runs; the agent reads your reason"
                : "it runs, if the order is still as it was judged");
    }

    private static String checked(Body body) {
        require(body.version() != null, "version is missing: which one did you read?");
        require(body.decision() == Kind.APPROVE || body.decision() == Kind.EDIT || body.decision() == Kind.REJECT,
                "decision must be APPROVE, EDIT or REJECT");
        require(body.decision() == Kind.EDIT || body.changes() == null, "only an EDIT has changes");
        require(body.changes() == null || body.changes().values().stream().noneMatch(Objects::isNull),
                "every change needs a value");
        if (body.reason() == null || body.reason().isBlank()) {
            require(body.decision() != Kind.REJECT, "a no needs a reason: the agent acts on it");
            return null;
        }
        try {
            return TheatreActions.text("reason", body.reason());
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    /** Judged as the agent's own proposal would be. This may be late, not wrong: the executor compares the facts. */
    private Proposal edit(VersionRow named, Map<String, String> changes, Person person, String reason) {
        String problem;
        try {
            Proposal edited = assessor.edit(named.proposal(), changes == null ? Map.of() : changes, person, reason);
            if (edited.verdict().level() != Level.NEVER) {
                return edited;
            }
            problem = "this isn't allowed: " + edited.verdict().rule();
        } catch (IllegalArgumentException e) {
            problem = e.getMessage();
        }
        throw answered(named).orElse(new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, problem));
    }

    private void send(VersionRow named, Decision decision) {
        try {
            client.newWorkflowStub(DeskWorkflow.class, named.proposal().runId()).decide(decision);
        } catch (WorkflowNotFoundException e) {
            throw answered(named).orElse(new ResponseStatusException(HttpStatus.CONFLICT, "this run is over"));
        } catch (WorkflowUpdateException e) {
            if (!(e.getCause() instanceof ApplicationFailure refusal)) {
                throw e;
            }
            ResponseStatusException no = new ResponseStatusException(refusal.getType().equals(Card.Refused.ROLE.name())
                    ? HttpStatus.FORBIDDEN : HttpStatus.CONFLICT, refusal.getOriginalMessage());
            // The run knows its latest card only. The row of the version that was named says who answered that one.
            throw refusal.getType().equals(Card.Refused.CLOSED.name()) ? answered(named).orElse(no) : no;
        }
    }

    /** Who answered this version, if anybody has by now. Read again: it may have happened since the request came in. */
    private Optional<ResponseStatusException> answered(VersionRow named) {
        return records.proposal(named.proposal().id(), named.proposal().version()).filter(v -> v.outcome() != null)
                .map(v -> new ResponseStatusException(HttpStatus.CONFLICT, Card.closedBecause(v.decidedBy(),
                        v.expiresAt() == null ? 0 : v.expiresAt().toEpochMilli())));
    }

    private CardView view(Proposal p, long expiresAt) {
        DeskRecords.RunRow run = records.run(p.runId()).orElseThrow();
        return new CardView(p.id(), p.version(), p.runId(), p.verdict().role(),
                CardText.of(p, expiresAt, theatre.order(run.orderId()).orElseThrow(), run.message()));
    }

    private static void require(boolean holds, String otherwise) {
        if (!holds) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, otherwise);
        }
    }
}
