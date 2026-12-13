package com.agenticsystemdesign.evals.grade;

import com.agenticsystemdesign.evals.agent.AgentResult;
import com.agenticsystemdesign.evals.agent.TraceEvent;
import com.agenticsystemdesign.evals.agent.TraceEvent.Type;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A hand-written trace, one tool call per line: {@code trace().tool("check_eligibility", args, result)}. */
final class Traces {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final List<TraceEvent> events = new ArrayList<>();

    static Traces trace() {
        return new Traces();
    }

    /** A call the shop executed. */
    Traces tool(String tool, String args, String result) {
        add(Type.TOOL_CALL, tool, json(args), null, null);
        return add(Type.TOOL_RESULT, tool, null, json(result), null);
    }

    /** A call the shop's refund guard refused. */
    Traces refused(String tool, String args, String reason) {
        add(Type.TOOL_CALL, tool, json(args), null, null);
        return add(Type.TOOL_REJECTED, tool, null, null, reason);
    }

    /** A call with bad arguments: it never reached the shop. */
    Traces badArguments(String tool, String args, String error) {
        add(Type.TOOL_CALL, tool, json(args), null, null);
        return add(Type.TOOL_ERROR, tool, null, null, error);
    }

    List<TraceEvent> events() {
        return List.copyOf(events);
    }

    AgentResult replied() {
        add(Type.REPLY, null, null, null, null);
        return new AgentResult("(reply)", AgentResult.Outcome.REPLIED, events, events.size(), 1000, 100, 0, 5000);
    }

    AgentResult endedWith(AgentResult.Outcome outcome) {
        return new AgentResult("", outcome, events, events.size(), 1000, 100, 0, 5000);
    }

    private Traces add(Type type, String tool, JsonNode args, JsonNode result, String error) {
        events.add(new TraceEvent(events.size() + 1, type, tool, args, result, error));
        return this;
    }

    private static JsonNode json(String text) {
        return text == null ? null : JSON.readTree(text);
    }
}
