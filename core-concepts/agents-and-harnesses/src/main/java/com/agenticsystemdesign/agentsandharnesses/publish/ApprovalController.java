package com.agenticsystemdesign.agentsandharnesses.publish;

import com.agenticsystemdesign.agentsandharnesses.contracts.AgentRunWorkflow;
import com.agenticsystemdesign.agentsandharnesses.contracts.Decision;
import com.agenticsystemdesign.agentsandharnesses.contracts.Requester;
import com.agenticsystemdesign.agentsandharnesses.contracts.Role;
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
 * <p><b>Guarantee:</b> a decision counts only if two checks pass, and either one can only narrow the other. Here, at
 * the edge: the caller is resolved from the <i>live</i> config ({@link Identity}) and must be a maintainer now
 * (someone unknown, or no longer a maintainer, gets 403), so removing a name from {@code agent.people.maintainers}
 * revokes it at once, open runs included. Then the decision goes to the run as a Temporal Update, whose validator
 * accepts it only for the hash it is waiting on and only from a name on the maintainer list frozen into the run at
 * intake (whatever role the Update claims), so someone made a maintainer later can't decide on it either. A refused
 * Update is never written to history and comes back here as 409 with the validator's reason. The Update's id is the
 * hash, the decider and the answer, so a retried POST gets the first one's result back instead of a 409. (The suite
 * bot decides in code, never over HTTP.)
 *
 * <p>Gap: an Update sent to Temporal directly skips this edge, so it meets only the frozen list (and on the laptop,
 * anyone who can reach Temporal can send one under any name). Production closes it with a Temporal authorizer that
 * limits UpdateWorkflowExecution to this service, and a signed approval token checked against the identity
 * provider's key.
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
        if (decider.role() != Role.MAINTAINER) {
            return problem(HttpStatus.FORBIDDEN, decider.name() + " is not a maintainer");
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
