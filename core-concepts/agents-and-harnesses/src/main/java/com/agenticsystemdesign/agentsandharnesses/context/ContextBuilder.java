package com.agenticsystemdesign.agentsandharnesses.context;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.gateway.Message;
import com.agenticsystemdesign.agentsandharnesses.gateway.ModelGateway;
import com.agenticsystemdesign.agentsandharnesses.gateway.RunScope;
import com.agenticsystemdesign.agentsandharnesses.gateway.ToolDefinition;
import com.agenticsystemdesign.agentsandharnesses.task.Findings;
import com.agenticsystemdesign.agentsandharnesses.task.RunLog.Logged;
import com.agenticsystemdesign.agentsandharnesses.task.Task;
import com.agenticsystemdesign.agentsandharnesses.task.TaskStore;
import com.agenticsystemdesign.agentsandharnesses.trace.Trace;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Decides what the model sees on the next call. The run log keeps everything (for recovery and the trace); the
 * prompt is a smaller working context built from it:
 * <ol>
 *   <li>the stable prefix: the system prompt and the task (and, before them, the tool definitions), never edited,
 *       so the provider's prompt cache can serve them every turn;</li>
 *   <li>if older exchanges were compacted: one progress note in their place;</li>
 *   <li>everything after that, appended in order, never rewritten.</li>
 * </ol>
 * Compaction breaks the cache at the point it edits, so it has to pay for itself. It happens only when the prompt
 * (its estimate, calibrated against the last real token count) passes {@code compact-at} of the window, enough turns are left to earn the cache miss back, and folding frees at
 * least {@code min-gain} of the window (a fold that saves 90 tokens and leaves the prompt over the line would just
 * happen again next turn: found by the smoke test). Once done, the same note is reused turn after turn.
 */
@Component
public class ContextBuilder {

    private final ModelGateway gateway;
    private final TaskStore tasks;
    private final Findings findings;
    private final Trace trace;
    private final AgentProperties.Context config;
    private final int replyTokens;

    public ContextBuilder(ModelGateway gateway, TaskStore tasks, Findings findings, Trace trace,
                          AgentProperties props) {
        this.gateway = gateway;
        this.tasks = tasks;
        this.findings = findings;
        this.trace = trace;
        this.config = props.context();
        this.replyTokens = props.limits().replyTokens();
    }

    public record View(List<Message> messages, int estimatedTokens, int compactedThrough) { }

    public View build(Task task, List<Logged> log, List<ToolDefinition> tools, RunScope scope) {
        View view = assemble(task.compactedThrough(), task.progressNote(), log, tools);
        int threshold = (int) (config.compactAt() * gateway.contextWindow());
        boolean turnsToEarnItBack = task.maxTurns() - task.turns() >= config.minTurnsLeftToCompact();
        // The estimate errs high (about 1.5x on Java code, measured live): scaled by the last call's real/estimated
        // ratio, so "60% of the window" means 60%, not 40%.
        double calibration = trace.calibration(task.id());
        if (view.estimatedTokens() * calibration + replyTokens <= threshold || !turnsToEarnItBack) {
            return view;
        }
        int boundary = boundary(log, config.keepRecentExchanges());
        if (boundary <= Math.max(2, task.compactedThrough())) {
            return view; // nothing old enough to fold away
        }
        List<Message> older = log.stream().filter(l -> l.seq() > 2 && l.seq() <= boundary).map(Logged::message)
                .toList();
        String note = ProgressNote.write(findings.of(task.id()), older);
        View compacted = assemble(boundary, note, log, tools);
        if ((view.estimatedTokens() - compacted.estimatedTokens()) * calibration
                < config.minGain() * gateway.contextWindow()) {
            return view; // not worth a cache miss yet
        }
        tasks.saveCompaction(task.id(), task.attempt(), boundary, note);
        trace.event(scope, "compacted", "messages 3-" + boundary + " -> progress note; about "
                + Math.round(view.estimatedTokens() * calibration) + " -> "
                + Math.round(compacted.estimatedTokens() * calibration) + " tokens (estimates x "
                + "%.2f".formatted(calibration) + ")");
        return compacted;
    }

    /** The view the model would get with messages up to {@code through} replaced by {@code note}. */
    public View assemble(int through, String note, List<Logged> log, List<ToolDefinition> tools) {
        List<Message> out = new ArrayList<>();
        for (Logged l : log) {
            if (l.seq() <= 2) {
                out.add(l.message()); // system prompt and task: the stable prefix
            }
        }
        if (through > 2 && note != null) {
            out.add(Message.user(note));
        }
        for (Logged l : log) {
            if (l.seq() > Math.max(2, through)) {
                out.add(l.message());
            }
        }
        return new View(out, gateway.estimateTokens(out, tools), through);
    }

    /** The last seq before the newest {@code keep} assistant turns: those stay verbatim, with their tool results. */
    static int boundary(List<Logged> log, int keep) {
        List<Integer> turns = log.stream().filter(l -> l.seq() > 2 && l.message().role() == Message.Role.ASSISTANT)
                .map(Logged::seq).toList();
        if (turns.size() <= keep) {
            return 0;
        }
        return turns.get(turns.size() - keep) - 1;
    }
}
