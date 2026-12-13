package com.agenticsystemdesign.agentsandharnesses.publish;

import com.agenticsystemdesign.agentsandharnesses.contracts.AgentRunWorkflow;
import com.agenticsystemdesign.agentsandharnesses.contracts.Decision;
import com.agenticsystemdesign.agentsandharnesses.contracts.Requester;
import com.agenticsystemdesign.agentsandharnesses.web.Identity;
import com.agenticsystemdesign.agentsandharnesses.web.RunAccess;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowNotFoundException;
import io.temporal.client.WorkflowUpdateException;
import io.temporal.failure.ApplicationFailure;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Where a maintainer reads a proposal and decides on it.
 *
 * <p><b>Guarantee:</b> nothing here decides whether a decision counts. The caller's identity is resolved at the edge
 * ({@link Identity}; someone it doesn't know gets 403), and the decision goes to the run as a Temporal Update. The
 * run's validator accepts it only for the hash it is waiting on and only from a maintainer; a refused Update is never
 * written to history and comes back here as 409 with the validator's reason.
 */
@RestController
@RequestMapping("/runs/{runId}")
public class ApprovalController {

    /** The body of {@code POST /runs/{id}/decision}: the hash the maintainer looked at, and their answer. */
    public record DecisionRequest(String snapshotHash, boolean approved, String comment) { }

    private final Proposals proposals;
    private final Identity identity;
    private final RunAccess access;
    private final WorkflowClient client;

    public ApprovalController(Proposals proposals, Identity identity, RunAccess access, WorkflowClient client) {
        this.proposals = proposals;
        this.identity = identity;
        this.access = access;
        this.client = client;
    }

    /** The run's pending proposal (or its latest), for the run's requester or a maintainer ({@link RunAccess}). */
    @GetMapping("/proposal")
    public ResponseEntity<?> proposal(@PathVariable String runId,
                                      @RequestHeader(name = Identity.HEADER, required = false) String user) {
        access.check(user, runId);
        return proposals.latest(runId).<ResponseEntity<?>>map(ResponseEntity::ok)
                .orElseGet(() -> problem(HttpStatus.NOT_FOUND, "run " + runId + " has no proposal"));
    }

    @PostMapping("/decision")
    public ResponseEntity<?> decide(@PathVariable String runId,
                                    @RequestHeader(name = Identity.HEADER, required = false) String user,
                                    @RequestBody DecisionRequest request) {
        Requester decider = identity.resolve(user).orElse(null);
        if (decider == null) {
            return problem(HttpStatus.FORBIDDEN, "unknown caller: send " + Identity.HEADER + " with a known name");
        }
        if (request.snapshotHash() == null || request.snapshotHash().isBlank()) {
            return problem(HttpStatus.BAD_REQUEST, "snapshotHash is required: the hash you reviewed");
        }
        var run = client.newWorkflowStub(AgentRunWorkflow.class, runId);
        try {
            String next = run.decide(new Decision(request.snapshotHash(), decider, request.approved(),
                    request.comment()));
            return ResponseEntity.ok(Map.of("runId", runId, "next", next));
        } catch (WorkflowUpdateException e) {
            return problem(HttpStatus.CONFLICT, reason(e));
        } catch (WorkflowNotFoundException e) {
            return problem(HttpStatus.NOT_FOUND, "no run " + runId + " is open");
        }
    }

    private static String reason(WorkflowUpdateException e) {
        return e.getCause() instanceof ApplicationFailure failure ? failure.getOriginalMessage()
                : String.valueOf(e.getCause() != null ? e.getCause().getMessage() : e.getMessage());
    }

    private static ResponseEntity<?> problem(HttpStatus status, String detail) {
        return ResponseEntity.of(ProblemDetail.forStatusAndDetail(status, detail)).build();
    }
}
