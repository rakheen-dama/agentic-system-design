package com.agenticsystemdesign.agentsandharnesses.context;

import com.agenticsystemdesign.agentsandharnesses.contracts.AgentRunWorkflow;
import com.agenticsystemdesign.agentsandharnesses.contracts.ChatMessage;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunIds;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunView;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolScope;
import com.agenticsystemdesign.agentsandharnesses.policy.ToolPolicy;
import com.agenticsystemdesign.agentsandharnesses.web.Identity;
import com.agenticsystemdesign.agentsandharnesses.web.RunAccess;
import io.temporal.client.WorkflowClient;
import java.util.List;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * {@code GET /runs/{id}/record}: the run record as written, every message in seq order, never rewritten.
 *
 * <p>{@code GET /runs/{id}/context}: what the model would see if the run asked for its next turn now. Read-only: it
 * builds the same view the model activity would, from the record, the trace and the run's frozen scope and limits
 * (its workflow's query), and writes nothing. A subagent's id shows the subagent's own record and prompt, with the
 * scope and limits its parent gave it. For the run's requester or a maintainer ({@link RunAccess}).
 */
@RestController
class ContextController {

    /** The view, sized: the prefix (whose fingerprint stays the same all run), the note, the history, the tokens. */
    record ContextReport(String runId, int nextSeq, int tools, int prefixMessages,
                         String prefixFingerprint, String progressNote, int foldedThroughSeq,
                         List<ChatMessage> history, int estimatedTokens, double calibration, int calibratedTokens,
                         int lastRealInputTokens, int window) {
    }

    private final RunRecord record;
    private final ContextBuilder contexts;
    private final WorkflowClient client;
    private final RunAccess access;

    ContextController(RunRecord record, ContextBuilder contexts, WorkflowClient client, RunAccess access) {
        this.record = record;
        this.contexts = contexts;
        this.client = client;
        this.access = access;
    }

    @GetMapping("/runs/{id}/record")
    List<RunRecord.Entry> record(@RequestHeader(name = Identity.HEADER, required = false) String user,
                                 @PathVariable String id) {
        access.check(user, id);
        return record.all(id);
    }

    @GetMapping("/runs/{id}/context")
    ContextReport context(@RequestHeader(name = Identity.HEADER, required = false) String user,
                          @PathVariable String id) {
        access.check(user, id);
        List<RunRecord.Entry> entries = record.all(id);
        if (entries.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "no run record for " + id);
        }
        int nextSeq = entries.getLast().seq() + 1;
        boolean subagent = RunIds.isSubagent(id);
        RunView run = viewOf(RunIds.mainRun(id)).orElseThrow(() -> new ResponseStatusException(
                HttpStatus.NOT_FOUND, "run " + RunIds.mainRun(id) + " can't be queried"));
        ToolScope scope = subagent ? ToolPolicy.forSubagent(run.scope()) : run.scope();
        int maxTurns = subagent ? run.limits().subagent().maxTurns() : run.limits().maxTurns();
        ContextView view = contexts.build(id, nextSeq, scope, subagent, maxTurns);
        return new ContextReport(id, nextSeq, view.tools().size(), view.prefix().size(),
                view.prefixFingerprint(), view.progressNote(), view.foldedThroughSeq(), view.history(),
                view.estimatedTokens(), view.calibration(), view.calibratedTokens(), view.lastRealInputTokens(),
                contexts.window());
    }

    /** The run's frozen scope and limits, from its workflow's query; empty if it can't be queried (or hasn't started). */
    private Optional<RunView> viewOf(String runId) {
        try {
            return Optional.ofNullable(client.newWorkflowStub(AgentRunWorkflow.class, runId).view())
                    .filter(view -> view.scope() != null && view.limits() != null);
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }
}
