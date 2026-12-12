package com.agenticsystemdesign.agentsandharnesses.context;

import com.agenticsystemdesign.agentsandharnesses.contracts.AgentRunWorkflow;
import com.agenticsystemdesign.agentsandharnesses.contracts.ChatMessage;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunView;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolScope;
import io.temporal.client.WorkflowClient;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * {@code GET /runs/{id}/context}: what the model would see if the run asked for its next turn now. Read-only: it
 * builds the same view the model activity would, from the record and the trace, and writes nothing.
 * {@code ?subagent=true} for a subagent's run id (its own record and prompt).
 */
@RestController
class ContextController {

    /** The view, sized: the prefix (whose fingerprint stays the same all run), the note, the history, the tokens. */
    record ContextReport(String runId, int nextSeq, boolean toolsKnown, int tools, int prefixMessages,
                         String prefixFingerprint, String progressNote, int foldedThroughSeq,
                         List<ChatMessage> history, int estimatedTokens, double calibration, int calibratedTokens,
                         int lastRealInputTokens, int window) {
    }

    private final RunRecord record;
    private final ContextBuilder contexts;
    private final WorkflowClient client;

    ContextController(RunRecord record, ContextBuilder contexts, WorkflowClient client) {
        this.record = record;
        this.contexts = contexts;
        this.client = client;
    }

    @GetMapping("/runs/{id}/context")
    ContextReport context(@PathVariable String id, @RequestParam(defaultValue = "false") boolean subagent) {
        List<RunRecord.Entry> entries = record.all(id);
        if (entries.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "no run record for " + id);
        }
        int nextSeq = entries.getLast().seq() + 1;
        Optional<ToolScope> scope = subagent ? Optional.empty() : scopeOf(id);
        ContextView view = contexts.build(id, nextSeq, scope.orElse(new ToolScope(Set.of(), null)), subagent);
        return new ContextReport(id, nextSeq, scope.isPresent(), view.tools().size(), view.prefix().size(),
                view.prefixFingerprint(), view.progressNote(), view.foldedThroughSeq(), view.history(),
                view.estimatedTokens(), view.calibration(), view.calibratedTokens(), view.lastRealInputTokens(),
                contexts.window());
    }

    /** The run's frozen tool scope, from the workflow's query; empty if the run can't be queried. */
    private Optional<ToolScope> scopeOf(String runId) {
        try {
            RunView view = client.newWorkflowStub(AgentRunWorkflow.class, runId).view();
            return Optional.ofNullable(view).map(RunView::scope);
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }
}
