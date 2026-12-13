package com.agenticsystemdesign.agentsandharnesses.publish;

import com.agenticsystemdesign.agentsandharnesses.contracts.AgentRunWorkflow;
import com.agenticsystemdesign.agentsandharnesses.contracts.Decision;
import com.agenticsystemdesign.agentsandharnesses.contracts.Requester;
import com.agenticsystemdesign.agentsandharnesses.web.Identity;
import com.agenticsystemdesign.agentsandharnesses.web.RunAccess;
import io.temporal.client.UpdateOptions;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowNotFoundException;
import io.temporal.client.WorkflowUpdateException;
import io.temporal.client.WorkflowUpdateStage;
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
 * run's validator accepts it only for the hash it is waiting on and only from a name on the maintainer list frozen
 * into the run at intake (whatever role the Update claims); a refused Update is never written to history and comes
 * back here as 409 with the validator's reason. The Update's id is the hash, the decider and the answer, so a retried
 * POST gets the first one's result back instead of a 409.
 *
 * <p>Laptop gap: anyone who can reach Temporal can send the Update under any name. Production checks a signed
 * approval token against the identity provider's key and limits UpdateWorkflowExecution with a Temporal authorizer.
 */
@RestController
@RequestMapping("/runs/{runId}")
public class ApprovalController {

    /** {@link AgentRunWorkflow#decide}'s Update name. */
    private static final String DECIDE = "decide";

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
        var decision = new Decision(request.snapshotHash(), decider, request.approved(), request.comment());
        try {
            String next = client.newUntypedWorkflowStub(runId).startUpdate(UpdateOptions.newBuilder(String.class)
                    .setUpdateName(DECIDE)
                    .setUpdateId(updateId(decision))
                    .setWaitForStage(WorkflowUpdateStage.COMPLETED)
                    .build(), decision).getResult();
            return ResponseEntity.ok(Map.of("runId", runId, "next", next));
        } catch (WorkflowUpdateException e) {
            return problem(HttpStatus.CONFLICT, reason(e));
        } catch (WorkflowNotFoundException e) {
            return problem(HttpStatus.NOT_FOUND, "no run " + runId + " is open");
        }
    }

    /** The same decision, sent again, is the same Update: Temporal hands back the first one's result. */
    static String updateId(Decision decision) {
        return decision.snapshotHash() + ":" + decision.decidedBy().name() + ":"
                + (decision.approved() ? "approve" : "reject");
    }

    private static String reason(WorkflowUpdateException e) {
        return e.getCause() instanceof ApplicationFailure failure ? failure.getOriginalMessage()
                : String.valueOf(e.getCause() != null ? e.getCause().getMessage() : e.getMessage());
    }

    private static ResponseEntity<?> problem(HttpStatus status, String detail) {
        return ResponseEntity.of(ProblemDetail.forStatusAndDetail(status, detail)).build();
    }
}
