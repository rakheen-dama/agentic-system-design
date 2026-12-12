package com.agenticsystemdesign.agentsandharnesses.agent;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.gateway.Message;
import com.agenticsystemdesign.agentsandharnesses.gateway.ModelGateway;
import com.agenticsystemdesign.agentsandharnesses.gateway.ModelRequest;
import com.agenticsystemdesign.agentsandharnesses.gateway.ModelResponse;
import com.agenticsystemdesign.agentsandharnesses.gateway.RunScope;
import com.agenticsystemdesign.agentsandharnesses.gateway.ToolDefinition;
import com.agenticsystemdesign.agentsandharnesses.tools.Tool;
import com.agenticsystemdesign.agentsandharnesses.tools.ToolContext;
import com.agenticsystemdesign.agentsandharnesses.tools.ToolExecutor;
import com.agenticsystemdesign.agentsandharnesses.tools.ToolResult;
import com.agenticsystemdesign.agentsandharnesses.tools.Tools;
import com.agenticsystemdesign.agentsandharnesses.trace.Trace;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeoutException;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A second agent loop for one focused question (the investigate tool). It gets a fresh conversation, read-only
 * tools (behind the same path guard), its own turn limit, and the parent task's budget. Every file it reads stays in
 * its own conversation; the parent gets back only the findings.
 */
@Component
public class Subagent {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String SYSTEM = """
            You answer one question about the Java code in the workspace. Use search_code and read_file to look.
            When you know the answer, call report_findings with at most 5 short findings, each naming the file and
            line it comes from. Paths are relative to the workspace root.""";

    private final ModelGateway gateway;
    private final ToolExecutor executor;
    private final Tools tools;
    private final Trace trace;
    private final int maxTurns;
    private final int replyTokens;
    private final Tool report;

    public Subagent(ModelGateway gateway, ToolExecutor executor, Tools tools, Trace trace, AgentProperties props) {
        this.gateway = gateway;
        this.executor = executor;
        this.tools = tools;
        this.trace = trace;
        this.maxTurns = props.subagent().maxTurns();
        this.replyTokens = props.limits().replyTokens();
        this.report = new Tool(new ToolDefinition("report_findings", "Return your findings and stop.",
                JSON.readTree("""
                        {"type":"object","properties":{"findings":{"type":"array","items":{"type":"string"}}},
                         "required":["findings"],"additionalProperties":false}""")),
                Tool.Kind.CONTROL, (args, ctx) -> new ToolResult(join(args.path("findings")),
                        ToolResult.Outcome.OK, ToolResult.Signal.FINISH));
    }

    public String investigate(String question, ToolContext parent) {
        RunScope scope = parent.scope().withAgent("subagent");
        ToolContext ctx = parent.withScope(scope);
        Map<String, Tool> available = new LinkedHashMap<>(tools.inScope(List.of("search_code", "read_file")));
        available.put(report.name(), report);
        List<ToolDefinition> definitions = Tools.definitions(available);
        List<Message> messages = new ArrayList<>(List.of(Message.system(SYSTEM), Message.user(question)));
        trace.event(scope, "subagent-start", question);
        for (int turn = 1; turn <= maxTurns; turn++) {
            // The parent's hard deadline holds in here too: a subagent is not a way around the run's limits.
            ModelResponse r;
            try {
                r = TimedCall.within(gateway, new ModelRequest(scope, "subagent", messages, definitions,
                        replyTokens, false), ctx.millisLeft());
            } catch (TimeoutException e) {
                return done(scope, messages, "The helper stopped at the run's hard deadline before it could answer.");
            }
            messages.add(r.toMessage());
            if (r.toolCalls().isEmpty()) {
                return done(scope, messages, r.content());
            }
            // One call at a time: a nested parallel batch would wait on permits the parent's batch holds.
            for (ToolExecutor.Executed e : executor.execute(r.toolCalls(), available, ctx, false)) {
                messages.add(Message.toolResult(e.call(), e.result().content()));
                if (e.result().signal() == ToolResult.Signal.FINISH) {
                    return done(scope, messages, e.result().content());
                }
            }
        }
        return done(scope, messages, "The helper ran out of turns (" + maxTurns + ") before it could answer.");
    }

    private String done(RunScope scope, List<Message> messages, String findings) {
        int kept = gateway.estimateTokens(messages, List.of());
        trace.event(scope, "subagent-done", "its own context grew to about " + kept + " tokens; returned about "
                + gateway.estimateTokens(List.of(Message.user(findings)), List.of()) + " to the parent");
        return "Findings from the helper:\n" + findings;
    }

    private static String join(JsonNode findings) {
        List<String> lines = new ArrayList<>();
        findings.forEach(f -> lines.add("- " + f.asString()));
        return lines.isEmpty() ? "(no findings)" : String.join("\n", lines);
    }
}
