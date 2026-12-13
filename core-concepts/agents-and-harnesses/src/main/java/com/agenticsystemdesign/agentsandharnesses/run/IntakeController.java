package com.agenticsystemdesign.agentsandharnesses.run;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.contracts.AgentRunWorkflow;
import com.agenticsystemdesign.agentsandharnesses.contracts.CodeHost;
import com.agenticsystemdesign.agentsandharnesses.contracts.Issue;
import com.agenticsystemdesign.agentsandharnesses.contracts.Limits;
import com.agenticsystemdesign.agentsandharnesses.contracts.Requester;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunIds;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunView;
import com.agenticsystemdesign.agentsandharnesses.contracts.TaskQueues;
import com.agenticsystemdesign.agentsandharnesses.contracts.TaskSpec;
import com.agenticsystemdesign.agentsandharnesses.fixtures.Issues;
import com.agenticsystemdesign.agentsandharnesses.policy.ToolPolicy;
import com.agenticsystemdesign.agentsandharnesses.web.Identity;
import com.agenticsystemdesign.agentsandharnesses.web.RunAccess;
import io.temporal.api.enums.v1.WorkflowIdConflictPolicy;
import io.temporal.api.enums.v1.WorkflowIdReusePolicy;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowExecutionAlreadyStarted;
import io.temporal.client.WorkflowNotFoundException;
import io.temporal.client.WorkflowOptions;
import io.temporal.client.WorkflowStub;
import java.net.URI;
import java.util.NoSuchElementException;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Intake: where a submission becomes a run, and everything the run may do is decided by code, once. Who asked
 * (resolved at the edge), the tools for that person on that issue (policy), the limits (config, frozen into the
 * {@code TaskSpec}) and the base revision (the destination's head now). One run per submission: the workflow id
 * comes from the requester and the {@code Idempotency-Key}, so a retried POST finds the run that already exists,
 * running or finished. Reading or cancelling a run is for its requester or a maintainer ({@link RunAccess}).
 */
@RestController
class IntakeController {

    static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    /** No '-' in a key, so the last '-' of a run id separates the requester from the key: ids never collide. */
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9._:]{1,64}");

    private final WorkflowClient client;
    private final Identity identity;
    private final Issues issues;
    private final ToolPolicy policy;
    private final CodeHost codeHost;
    private final RunAccess access;
    private final AgentProperties properties;

    IntakeController(WorkflowClient client, Identity identity, RunAccess access, Issues issues, ToolPolicy policy,
                     CodeHost codeHost, AgentProperties properties) {
        this.client = client;
        this.identity = identity;
        this.access = access;
        this.issues = issues;
        this.policy = policy;
        this.codeHost = codeHost;
        this.properties = properties;
    }

    record TaskRequest(String issueId) { }

    record Submitted(String runId) { }

    @PostMapping("/tasks")
    ResponseEntity<Submitted> submit(@RequestHeader(name = Identity.HEADER, required = false) String user,
                                     @RequestHeader(name = IDEMPOTENCY_KEY, required = false) String key,
                                     @RequestBody TaskRequest request) {
        Requester requester = known(user);
        if (key == null || !KEY.matcher(key).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    IDEMPOTENCY_KEY + " is required: 1-64 letters, digits or . _ :");
        }
        Issue issue = issue(request.issueId());
        String runId = RunIds.run(requester.name(), key);
        var spec = new TaskSpec(key, issue.id(), requester, issue.audience(),
                policy.scopeFor(requester, issue.audience()), limits(),
                codeHost.head(properties.approval().destination()), false, properties.people().suiteBot());
        start(runId, spec);
        return ResponseEntity.accepted().location(URI.create("/runs/" + runId)).body(new Submitted(runId));
    }

    /** The run as its workflow sees it now, for its requester or a maintainer ({@link RunAccess}). */
    @GetMapping("/runs/{runId}")
    RunView view(@RequestHeader(name = Identity.HEADER, required = false) String user, @PathVariable String runId) {
        access.check(user, runId);
        notASubagent(runId);
        try {
            return client.newWorkflowStub(AgentRunWorkflow.class, runId).view();
        } catch (WorkflowNotFoundException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "no run " + runId);
        }
    }

    /**
     * Cancels a run, for its requester or a maintainer ({@link RunAccess}): the run saves its outcome and findings
     * and gives its slot back before it ends.
     */
    @PostMapping("/runs/{runId}/cancel")
    ResponseEntity<Void> cancel(@RequestHeader(name = Identity.HEADER, required = false) String user,
                                @PathVariable String runId) {
        access.check(user, runId);
        notASubagent(runId);
        try {
            WorkflowStub.fromTyped(client.newWorkflowStub(AgentRunWorkflow.class, runId)).cancel();
        } catch (WorkflowNotFoundException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "no open run " + runId);
        }
        return ResponseEntity.accepted().build();
    }

    /**
     * Starts the run, or finds it: a running run with this id is reused ({@code USE_EXISTING}), and a closed one
     * is never started again ({@code REJECT_DUPLICATE}), so the duplicate gets the same run either way.
     */
    private void start(String runId, TaskSpec spec) {
        AgentRunWorkflow run = client.newWorkflowStub(AgentRunWorkflow.class, WorkflowOptions.newBuilder()
                .setTaskQueue(TaskQueues.AGENT_RUNS)
                .setWorkflowId(runId)
                .setWorkflowIdConflictPolicy(WorkflowIdConflictPolicy.WORKFLOW_ID_CONFLICT_POLICY_USE_EXISTING)
                .setWorkflowIdReusePolicy(WorkflowIdReusePolicy.WORKFLOW_ID_REUSE_POLICY_REJECT_DUPLICATE)
                .build());
        try {
            WorkflowClient.start(run::run, spec);
        } catch (WorkflowExecutionAlreadyStarted finished) {
            // the run for this key already ended: it is still the run of this submission
        }
    }

    /** The limits from config, frozen into this run: a later config change never reaches it. */
    private Limits limits() {
        AgentProperties.Limits limits = properties.limits();
        AgentProperties.Subagent subagent = properties.subagent();
        return new Limits(limits.maxTurns(), (int) limits.softDeadline().toSeconds(),
                (int) limits.hardDeadline().toSeconds(), properties.budgetUsd(), limits.repeatNudgeAt(),
                limits.repeatStopAt(), limits.repairLimit(), limits.replyTokens(), properties.tools().maxParallel(),
                properties.approval().timeout().toSeconds(),
                new Limits.Subagent(subagent.maxTurns(), subagent.budgetShare(), subagent.findingsMaxChars()));
    }

    /** A subagent is part of its run: it is seen through the run, and cancelled with it, never on its own. */
    private static void notASubagent(String runId) {
        if (RunIds.isSubagent(runId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, runId + " is a subagent: see or cancel "
                    + RunIds.mainRun(runId));
        }
    }

    private Requester known(String user) {
        return identity.resolve(user).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.FORBIDDEN, "unknown person: set " + Identity.HEADER));
    }

    private Issue issue(String issueId) {
        try {
            return issues.get(issueId);
        } catch (NoSuchElementException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage());
        }
    }
}
