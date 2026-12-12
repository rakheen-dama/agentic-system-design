package com.agenticsystemdesign.contextengineering.ledger;

import com.agenticsystemdesign.contextengineering.gateway.CallObserver;
import com.agenticsystemdesign.contextengineering.gateway.Message;
import com.agenticsystemdesign.contextengineering.gateway.ModelRequest;
import com.agenticsystemdesign.contextengineering.gateway.ModelResponse;
import com.agenticsystemdesign.contextengineering.gateway.ModelResponse.Usage;
import com.agenticsystemdesign.contextengineering.gateway.ToolCall;
import com.agenticsystemdesign.contextengineering.gateway.ToolDefinition;
import com.agenticsystemdesign.contextengineering.tokens.TokenEstimator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Records the exact input of every model call, and splits it into sections with a token count each.
 *
 * <p>This is the first thing to reach for when the model "ignored" something (the lesson's evidence-selection
 * deep dive): did the damage report reach the model at all, and where in the context was it? Without the exact
 * input, missing evidence and overlooked evidence look the same.
 *
 * <p>Sections come from each message's {@code section} tag, which the application sets as it assembles context:
 * system, preload, history, tool-call, tool-result, case-update, summary, customer. Tool definitions are a
 * section of their own: they cost tokens on every call whether or not a tool is used.
 *
 * <p>In memory, for the most recent runs only: a production system would write this to its trace store (with
 * customer data handled like any other customer data).
 */
public class ContextLedger implements CallObserver {

    private static final int MAX_RUNS = 200;

    private final Map<String, List<Entry>> runs = Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, List<Entry>> eldest) {
            return size() > MAX_RUNS;
        }
    });
    private final double charsPerToken;

    public ContextLedger(double charsPerToken) {
        this.charsPerToken = charsPerToken;
    }

    /**
     * One model call: what went in, section by section, and what came out.
     *
     * @param sections estimated tokens per section, in the order they first appear in the context
     */
    public record Entry(int call, String purpose, String model, int messages, List<String> tools,
                        Map<String, Integer> sections, Usage usage, double costUsd, long totalMs,
                        List<String> toolCalls, String finish, ModelRequest request) {

        public int estimatedInputTokens() {
            return sections.values().stream().mapToInt(Integer::intValue).sum();
        }
    }

    @Override
    public void onCall(ModelRequest request, ModelResponse response) {
        List<Entry> entries = runs.computeIfAbsent(request.runId(), id -> Collections.synchronizedList(new ArrayList<>()));
        Map<String, Integer> sections = new LinkedHashMap<>();
        if (!request.tools().isEmpty()) {
            sections.put("tool-definitions", TokenEstimator.estimateTools(request.tools(), charsPerToken));
        }
        for (Message m : request.messages()) {
            sections.merge(m.section(), TokenEstimator.estimate(m, charsPerToken), Integer::sum);
        }
        synchronized (entries) { // two requests on one run must not take the same call number
            entries.add(new Entry(entries.size() + 1, request.purpose(), response.model(), request.messages().size(),
                    request.tools().stream().map(ToolDefinition::name).toList(), sections, response.usage(),
                    response.costUsd(), response.timings().totalMs(),
                    response.toolCalls().stream().map(ToolCall::name).toList(),
                    String.valueOf(response.finishReason()), request));
        }
    }

    public List<Entry> calls(String runId) {
        List<Entry> entries = runs.get(runId);
        if (entries == null) {
            return List.of();
        }
        synchronized (entries) {
            return List.copyOf(entries);
        }
    }

    public Optional<Entry> call(String runId, int call) {
        return calls(runId).stream().filter(e -> e.call() == call).findFirst();
    }

    /**
     * The context the way a chat template lays it out: role markers between the parts, tool definitions after the
     * system prompt, tool requests and results inline, and an open assistant marker where generation starts.
     * Each model has its own exact markers; this generic form shows the order and the content, which is what
     * matters for "what did the model see?".
     */
    public static String render(ModelRequest request) {
        StringBuilder out = new StringBuilder();
        boolean toolsShown = false;
        for (Message m : request.messages()) {
            out.append("<|").append(m.role().name().toLowerCase(Locale.ROOT)).append("|>  [")
                    .append(m.section()).append("]\n");
            if (m.compaction() != null) {
                out.append("(provider summary, signed)\n");
            }
            if (m.role() == Message.Role.TOOL) {
                out.append("Tool result [").append(m.toolCallId()).append("]: ");
            }
            out.append(m.content());
            for (ToolCall c : m.toolCalls()) {
                out.append("\nTool request [").append(c.id()).append("]: ").append(c.name()).append('(')
                        .append(c.arguments() != null ? c.arguments() : c.rawArguments()).append(')');
            }
            out.append("\n");
            if (m.role() == Message.Role.SYSTEM && !toolsShown && !request.tools().isEmpty()) {
                out.append("\nAvailable tools:\n").append(request.tools().stream()
                        .map(t -> "- " + t.name() + ": " + t.description() + "  args: " + t.parameters())
                        .collect(Collectors.joining("\n"))).append("\n");
                toolsShown = true;
            }
            out.append("</s>\n");
        }
        return out.append("<|assistant|>\n").toString();
    }
}
