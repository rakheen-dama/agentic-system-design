package com.agenticsystemdesign.goalmonitoring.agent;

import com.agenticsystemdesign.goalmonitoring.festival.Festival;
import com.agenticsystemdesign.goalmonitoring.festival.Festival.Shift;
import com.agenticsystemdesign.goalmonitoring.festival.RotaDraft;
import com.agenticsystemdesign.goalmonitoring.gateway.ToolCall;
import com.agenticsystemdesign.goalmonitoring.gateway.ToolDefinition;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The agent's hands: the festival's facts and the run's draft, and nothing else. The goal isn't here, so no tool can
 * read it or change it. The tools behave like any rota system: they refuse a volunteer who can't do the shift, and say
 * what is still open. They don't know the rules that belong to this goal (two shifts at most, the promises), and they
 * don't warn about a double booking.
 */
public final class RotaTools {

    static final String FINISH = "finish";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final Festival festival;
    private final RotaDraft draft;

    public RotaTools(Festival festival, RotaDraft draft) {
        this.festival = festival;
        this.draft = draft;
    }

    /** @param change what the call did, or null when it was refused; {@code refused} then says what it asked for */
    record Used(String result, String change, String refused) { }

    List<ToolDefinition> definitions() {
        return List.of(
                definition("assign", "Put a volunteer on a shift. Replaces whoever is on it.", "shift", "volunteer"),
                definition("clear", "Take the volunteer off a shift.", "shift"),
                definition(FINISH, "Report that the rota is complete and correct.", "summary"));
    }

    /** Runs {@code assign} or {@code clear}. {@code finish} changes nothing, and is answered elsewhere. */
    Used use(ToolCall call) {
        String shift = argument(call, "shift");
        String volunteer = argument(call, "volunteer");
        boolean known = festival.shiftIds().contains(shift);
        return switch (call.name()) {
            case "assign" -> known && festival.volunteerNames().contains(volunteer)
                    ? assign(festival.shift(shift), volunteer) : unknown(call);
            case "clear" -> known ? clear(shift) : unknown(call);
            default -> new Used("Error: there is no tool named " + call.name() + ".", null, call.name());
        };
    }

    private Used assign(Shift shift, String volunteer) {
        String asked = shift.id() + "=" + volunteer;
        List<String> able = festival.whoCanDo(shift);
        if (!able.contains(volunteer)) {
            return new Used("Not changed: %s can't do %s. It can be done by %s."
                    .formatted(volunteer, shift.id(), String.join(", ", able)), null, asked);
        }
        draft.assign(shift.id(), volunteer);
        return new Used("%s is now %s. %s now has: %s. %s".formatted(shift.id(), volunteer, volunteer,
                String.join(", ", draft.snapshot().shiftsOf(volunteer)), stillOpen()), asked, null);
    }

    private Used clear(String shift) {
        draft.clear(shift);
        return new Used("%s is now empty. %s".formatted(shift, stillOpen()), "-" + shift, null);
    }

    private static Used unknown(ToolCall call) {
        return new Used("Error: unknown shift or volunteer.", null, call.name() + " " + call.rawArguments());
    }

    private String stillOpen() {
        List<String> open = draft.snapshot().open();
        return open.isEmpty() ? "No shift is open." : "Still open: " + String.join(", ", open) + ".";
    }

    /** An empty string for an argument that isn't there, or when the arguments weren't a JSON object. */
    static String argument(ToolCall call, String name) {
        return call.arguments() == null ? "" : call.arguments().path(name).asString("");
    }

    private ToolDefinition definition(String name, String description, String... parameters) {
        ObjectNode schema = JSON.createObjectNode().put("type", "object");
        ObjectNode properties = schema.putObject("properties");
        for (String parameter : parameters) {
            ObjectNode property = properties.putObject(parameter).put("type", "string");
            switch (parameter) {
                case "shift" -> property.set("enum", enumOf(festival.shiftIds()));
                case "volunteer" -> property.set("enum", enumOf(festival.volunteerNames()));
                default -> { } // the summary is free text
            }
        }
        schema.set("required", enumOf(List.of(parameters)));
        return new ToolDefinition(name, description, schema);
    }

    private static JsonNode enumOf(List<String> values) {
        return JSON.valueToTree(values);
    }
}
