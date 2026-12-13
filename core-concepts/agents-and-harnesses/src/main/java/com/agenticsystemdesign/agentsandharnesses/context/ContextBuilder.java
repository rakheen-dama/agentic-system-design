package com.agenticsystemdesign.agentsandharnesses.context;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.context.RunRecord.Entry;
import com.agenticsystemdesign.agentsandharnesses.contracts.ChatMessage;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolCall;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolDefinition;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolDefinitions;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolScope;
import com.agenticsystemdesign.agentsandharnesses.contracts.Trace;
import com.agenticsystemdesign.agentsandharnesses.contracts.TraceEvent;
import com.agenticsystemdesign.agentsandharnesses.gateway.TokenEstimator;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Decides what the model sees on a call: a view derived from the run record, which itself never changes.
 *
 * <p>Guarantees:
 * <ul>
 *   <li><b>A byte-identical prefix</b>: tool definitions, the system message and the task (seq 0), the same on every
 *       turn and every worker, so the provider can serve it from its prompt cache.</li>
 *   <li><b>The prompt fits and keeps what matters</b>: past the {@link FoldRule}, older exchanges become a
 *       {@link ProgressNote} that keeps decisions and failed attempts; the newest exchanges stay verbatim.</li>
 *   <li><b>Every tool call is followed by its results</b>, never split by a fold; a call with no recorded result
 *       (refused before it ran) gets one saying so.</li>
 *   <li><b>Hysteresis without stored state</b>: the fold is never saved. It is replayed from the record, turn by
 *       turn, with the same rule and each turn's real token count from the trace ({@link TokenEstimator#ratio}, never
 *       a process's own calibration), so every worker derives the same fold, and the note changes only on the turn
 *       the rule fires again. Like the workspace, the view is derived state.</li>
 * </ul>
 */
@Component
public class ContextBuilder {

    private final RunRecord record;
    private final ToolDefinitions definitions;
    private final Trace trace;
    private final AgentProperties properties;

    public ContextBuilder(RunRecord record, ToolDefinitions definitions, Trace trace, AgentProperties properties) {
        this.record = record;
        this.definitions = definitions;
        this.trace = trace;
        this.properties = properties;
    }

    /**
     * The view for a model reply to be recorded at {@code replySeq}: built from the record before it.
     *
     * @param maxTurns the run's turn cap (frozen with the run): compaction only pays with turns left to earn it back
     */
    public ContextView build(String runId, int replySeq, ToolScope scope, boolean subagent, int maxTurns) {
        List<Entry> entries = record.before(runId, replySeq);
        if (entries.isEmpty() || entries.getFirst().seq() != 0) {
            throw new IllegalStateException("run " + runId + " has no task at seq 0");
        }
        List<ToolDefinition> tools = definitions.offered(scope);
        List<ChatMessage> prefix = List.of(ChatMessage.system(SystemPrompts.of(subagent)),
                entries.getFirst().toChatMessage());
        List<Entry> history = entries.subList(1, entries.size());
        FoldRule rule = foldRule(maxTurns);
        Map<Integer, Integer> realInput = realInputBySeq(runId);

        // Each earlier reply marks a call that was made; replySeq is the one about to be made.
        List<Integer> calls = new ArrayList<>(history.stream()
                .filter(e -> e.role() == RunRecord.Role.ASSISTANT).map(Entry::seq).toList());
        calls.add(replySeq);

        int folded = 0;
        double calibration = 1.0;
        int lastReal = 0;
        ContextView view = null;
        for (int i = 0; i < calls.size(); i++) {
            int seq = calls.get(i);
            List<Entry> seen = history.stream().filter(e -> e.seq() < seq).toList();
            view = assemble(tools, prefix, seen, folded, calibration, lastReal);
            int candidate = rule.boundary(seen);
            if (candidate > folded) {
                ContextView compacted = assemble(tools, prefix, seen, candidate, calibration, lastReal);
                if (rule.worthFolding(view.estimatedTokens(), compacted.estimatedTokens(), calibration, i + 1)) {
                    folded = candidate;
                    view = compacted;
                }
            }
            Integer real = realInput.get(seq);
            if (real != null) {
                calibration = TokenEstimator.ratio(real, view.estimatedTokens());
                lastReal = real;
            }
        }
        return view;
    }

    /** The window the harness budgets for (Ollama ignores num_ctx on MLX, so the app enforces it). */
    public int window() {
        return "anthropic".equals(properties.model().provider())
                ? properties.anthropic().contextWindow() : properties.model().contextWindow();
    }

    private FoldRule foldRule(int maxTurns) {
        AgentProperties.Context context = properties.context();
        return new FoldRule(context.compactAt(), context.minTurnsLeftToCompact(), context.minGain(),
                context.keepRecentExchanges(), window(), maxTurns);
    }

    private static ContextView assemble(List<ToolDefinition> tools, List<ChatMessage> prefix, List<Entry> seen,
                                        int foldedThrough, double calibration, int lastReal) {
        String note = foldedThrough == 0 ? null
                : ProgressNote.write(seen.stream().filter(e -> e.seq() <= foldedThrough).toList());
        List<ChatMessage> history = messages(seen.stream().filter(e -> e.seq() > foldedThrough).toList());
        var messages = new ArrayList<>(prefix);
        if (note != null) {
            messages.add(ChatMessage.user(note));
        }
        messages.addAll(history);
        return new ContextView(tools, prefix, note, foldedThrough, history, TokenEstimator.raw(tools, messages),
                calibration, lastReal);
    }

    /**
     * Record entries as messages: each assistant message is followed by one result per call, in call order, taken
     * from the results recorded before the next assistant message (call ids are only unique within a turn).
     */
    static List<ChatMessage> messages(List<Entry> entries) {
        List<ChatMessage> out = new ArrayList<>();
        for (int i = 0; i < entries.size(); i++) {
            Entry entry = entries.get(i);
            if (entry.role() == RunRecord.Role.TOOL) {
                continue; // placed right after the call it answers
            }
            out.add(entry.toChatMessage());
            if (entry.role() != RunRecord.Role.ASSISTANT) {
                continue;
            }
            Map<String, Entry> results = new HashMap<>();
            for (int j = i + 1; j < entries.size() && entries.get(j).role() != RunRecord.Role.ASSISTANT; j++) {
                if (entries.get(j).role() == RunRecord.Role.TOOL) {
                    results.putIfAbsent(entries.get(j).toolCallId(), entries.get(j));
                }
            }
            for (ToolCall call : uniqueById(entry.toolCalls())) {
                Entry result = results.get(call.id());
                out.add(result != null ? result.toChatMessage()
                        : ChatMessage.toolResult(call.id(), "No result: the harness did not run this call."));
            }
        }
        return out;
    }

    private static List<ToolCall> uniqueById(List<ToolCall> calls) {
        Map<String, ToolCall> byId = new LinkedHashMap<>();
        calls.forEach(call -> byId.putIfAbsent(call.id(), call));
        return List.copyOf(byId.values());
    }

    /** Each model call's input tokens as the provider counted them, by the seq of its reply. */
    private Map<Integer, Integer> realInputBySeq(String runId) {
        Map<Integer, Integer> real = new HashMap<>();
        for (TraceEvent event : trace.events(runId)) {
            if (event.kind() == TraceEvent.Kind.MODEL_CALL && event.usage() != null
                    && event.usage().inputTokens() > 0) {
                real.put(event.seq(), event.usage().inputTokens());
            }
        }
        return real;
    }
}
