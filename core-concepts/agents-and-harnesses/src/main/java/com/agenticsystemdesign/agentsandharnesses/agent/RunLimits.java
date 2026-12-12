package com.agenticsystemdesign.agentsandharnesses.agent;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.gateway.Message;
import com.agenticsystemdesign.agentsandharnesses.gateway.ToolCall;
import com.agenticsystemdesign.agentsandharnesses.task.Task;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * What stops a run that doesn't stop itself. Checked by the harness before every model call, from counters kept in
 * the database (so a new worker doesn't reset them):
 * <ul>
 *   <li>turns: the main loop's model calls;</li>
 *   <li>time: active time only (waiting for approval doesn't count). At the soft deadline, or two turns before the
 *       turn limit, the model is asked to wrap up, once. At the hard deadline the harness ends the run, whatever
 *       the model is asking for;</li>
 *   <li>repeats: the same tool call with the same arguments getting the same result, again and again, is a loop:
 *       nudge, then stop. The result is part of the key: running the tests again after an edit is progress, and
 *       the first version of this check (name + arguments only) stopped a live run for exactly that;</li>
 *   <li>repairs: failed tool calls in a row (bad arguments, unknown tools) mean the model can't make progress.</li>
 * </ul>
 * Dollars are capped in the gateway (every call, subagent included).
 */
@Component
public class RunLimits {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final AgentProperties.Limits config;

    public RunLimits(AgentProperties props) {
        this.config = props.limits();
    }

    public sealed interface Verdict {
        record Continue() implements Verdict { }
        record WrapUp(String why) implements Verdict { }
        record Nudge(String message) implements Verdict { }
        record Stop(String reason) implements Verdict { }
    }

    public Verdict beforeTurn(Task task, long activeMs) {
        if (task.turns() >= task.maxTurns()) {
            return new Verdict.Stop("turn limit reached (" + task.maxTurns() + " model calls)");
        }
        if (activeMs >= task.hardDeadlineMs()) {
            return new Verdict.Stop("hard deadline reached (" + task.hardDeadlineMs() / 1000 + " s of active time)");
        }
        if (!task.wrapUpSent() && activeMs >= task.softDeadlineMs()) {
            return new Verdict.WrapUp("the soft deadline (" + task.softDeadlineMs() / 1000 + " s) has passed");
        }
        if (!task.wrapUpSent() && task.turns() >= task.maxTurns() - 2) {
            return new Verdict.WrapUp("only " + (task.maxTurns() - task.turns()) + " model calls are left");
        }
        return new Verdict.Continue();
    }

    /** How long the next model call may take before the hard deadline. */
    public long remainingMs(Task task, long activeMs) {
        return Math.max(0, task.hardDeadlineMs() - activeMs);
    }

    /**
     * Looks at every tool call the model has made in this run (from the run log) for the ones just made: the same
     * call with the same result past the nudge count gets a note; past the stop count, the run ends.
     */
    public Verdict afterTools(List<Message> log, List<ToolCall> justMade) {
        Map<String, String> results = new HashMap<>();
        for (Message m : log) {
            if (m.role() == Message.Role.TOOL) {
                results.put(m.toolCallId(), m.content());
            }
        }
        Map<String, Integer> counts = new HashMap<>();
        for (Message m : log) {
            for (ToolCall c : m.toolCalls()) {
                counts.merge(key(c, results.get(c.id())), 1, Integer::sum);
            }
        }
        Verdict nudge = new Verdict.Continue();
        for (ToolCall c : justMade) {
            int n = counts.getOrDefault(key(c, results.get(c.id())), 0);
            if (n >= config.repeatStopAt()) {
                return new Verdict.Stop("stuck: " + c.name() + " called " + n + " times with the same arguments "
                        + "and the same result");
            }
            if (n >= config.repeatNudgeAt() && nudge instanceof Verdict.Continue) {
                nudge = new Verdict.Nudge("The harness says: you have called " + c.name() + " " + n + " times with "
                        + "the same arguments " + c.rawArguments() + " and got the same result each time. Try "
                        + "something different, or call finish_task.");
            }
        }
        return nudge; // only after every call was checked for a stop (found by review)
    }

    public int repairLimit() {
        return config.repairLimit();
    }

    /**
     * name + arguments (keys sorted: {"b":1,"a":2} is {"a":2,"b":1}) + the result it got. A big result is stored
     * as a new artifact each time, so its reference (A-12, A-13) is taken out first: the same output is the same
     * result whatever it was filed under (found by review).
     */
    static String key(ToolCall c, String result) {
        String r = result == null ? "" : normalizeArtifactHeader(result);
        return c.name() + " " + (c.arguments() == null ? c.rawArguments() : canonical(c.arguments())) + " -> "
                + Integer.toHexString(r.hashCode());
    }

    private static final java.util.regex.Pattern ARTIFACT_REF = java.util.regex.Pattern.compile("\\bA-\\d+\\b");

    /** Only the excerpt's first line names the artifact; the content below is left alone (found by review). */
    private static String normalizeArtifactHeader(String result) {
        if (!result.startsWith("[A-")) {
            return result;
        }
        int nl = result.indexOf('\n');
        String header = nl < 0 ? result : result.substring(0, nl);
        return ARTIFACT_REF.matcher(header).replaceAll("A-*") + (nl < 0 ? "" : result.substring(nl));
    }

    private static String canonical(JsonNode node) {
        if (node.isObject()) {
            TreeMap<String, Object> sorted = new TreeMap<>();
            node.properties().forEach(e -> sorted.put(e.getKey(), canonical(e.getValue())));
            return JSON.writeValueAsString(sorted);
        }
        return node.toString();
    }
}
