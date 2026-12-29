package com.agenticsystemdesign.codeexecution.naive;

import com.agenticsystemdesign.codeexecution.analyst.Answer;
import com.agenticsystemdesign.codeexecution.analyst.SharedPrompt;
import com.agenticsystemdesign.codeexecution.gateway.Message;
import com.agenticsystemdesign.codeexecution.gateway.ModelException;
import com.agenticsystemdesign.codeexecution.gateway.ModelGateway;
import com.agenticsystemdesign.codeexecution.gateway.ModelRequest;
import com.agenticsystemdesign.codeexecution.gateway.ModelResponse;
import com.agenticsystemdesign.codeexecution.gateway.ToolCall;
import com.agenticsystemdesign.codeexecution.gateway.ToolDefinition;
import com.agenticsystemdesign.codeexecution.run.Run;
import com.agenticsystemdesign.codeexecution.shop.Delivery;
import com.agenticsystemdesign.codeexecution.tools.Door;
import com.agenticsystemdesign.codeexecution.tools.Tool;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Without the fix: the model calls the same two tools, and every row that it asks for is in its context. */
public final class ToolLoop {

    private static final int LONGEST_REPLY = 1200;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PROMPT = SharedPrompt.FACTS + """

            Answer Ines with the help of the tools. When you know the answer, give it in a short sentence, then one line \
            for each customer or box that counts, with its id and the value that decided. If nothing matches, tell her \
            so. First check that the tools' answers hold what the question asks about. If they don't, reply with one \
            line that starts with "Can't tell:" and names what is missing. Don't put something else in its place. For \
            example, Ines: Which boxes had the wrong vegetables in them?
            Can't tell: nothing here says what was in a box.
            """;

    private final ModelGateway gateway;
    private final List<Tool> tools;
    private final Function<List<Tool>, Door> doors;

    public ToolLoop(ModelGateway gateway, List<Tool> tools, Function<List<Tool>, Door> doors) {
        this.gateway = gateway;
        this.tools = tools;
        this.doors = doors;
    }

    public Answer ask(Run run, String question) {
        Door door = doors.apply(tools);
        List<ToolDefinition> definitions = tools.stream().map(ToolLoop::definition).toList();
        var talk = new ArrayList<>(List.of(Message.system(PROMPT), Message.user("Ines: " + question)));
        while (true) { // until the run has made its last call
            ModelResponse reply;
            try {
                reply = gateway.complete(run, new ModelRequest("plain", talk, definitions, LONGEST_REPLY,
                        false, null, 0.0));
            } catch (ModelException e) {
                if (e.kind() != ModelException.Kind.MALFORMED_TOOL_CALL) {
                    throw e;
                }
                talk.add(Message.user("That tool call could not be read. Call it again."));
                continue;
            }
            switch (reply.finishReason()) {
                case STOP -> {
                    return Answer.said(reply.content(), door.reads());
                }
                case LENGTH -> { // cut off, so it isn't an answer
                    return Answer.said("", door.reads());
                }
                case TOOL_CALLS -> {
                    talk.add(reply.toMessage());
                    for (ToolCall call : reply.toolCalls()) {
                        talk.add(Message.toolResult(call, text(door.call(call.name(), call.arguments()))));
                    }
                }
            }
        }
    }

    private static String text(Door.Reply reply) {
        if (reply.refused() != null) {
            return "refused: " + reply.refused();
        }
        return reply.result() instanceof List<?> rows ? csv(rows) : JSON.writeValueAsString(reply.result());
    }

    /** About 34 tokens a row; as JSON it would be 62. */
    private static String csv(List<?> rows) {
        return "id,day,round,customer,week,due,minutes_late,late\n" + rows.stream().map(Delivery.class::cast)
                .map(d -> "%d,%s,%s,%s,%d,%s,%s,%s".formatted(d.id(), d.day(), d.round(), d.customer(), d.week(), d.due(),
                        d.minutesLate() == null ? "-" : d.minutesLate(), d.late() ? "True" : "False"))
                .collect(Collectors.joining("\n"));
    }

    private static ToolDefinition definition(Tool tool) {
        ObjectNode parameters = JSON.createObjectNode().put("type", "object");
        ObjectNode properties = parameters.putObject("properties");
        tool.parameters().forEach(parameter -> properties.putObject(parameter.name()).put("type", "string"));
        tool.parameters().forEach(parameter -> parameters.withArray("required").add(parameter.name()));
        return new ToolDefinition(tool.name(), tool.description(), parameters);
    }
}
