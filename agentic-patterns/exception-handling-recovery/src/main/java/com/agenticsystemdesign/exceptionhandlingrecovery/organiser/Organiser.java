package com.agenticsystemdesign.exceptionhandlingrecovery.organiser;

import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Need;
import com.agenticsystemdesign.exceptionhandlingrecovery.booking.PlanRequest;
import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Requirement;
import com.agenticsystemdesign.exceptionhandlingrecovery.gateway.Message;
import com.agenticsystemdesign.exceptionhandlingrecovery.gateway.ModelException;
import com.agenticsystemdesign.exceptionhandlingrecovery.gateway.ModelGateway;
import com.agenticsystemdesign.exceptionhandlingrecovery.gateway.ModelRequest;
import com.agenticsystemdesign.exceptionhandlingrecovery.gateway.ModelResponse;
import com.agenticsystemdesign.exceptionhandlingrecovery.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.exceptionhandlingrecovery.run.LimitException;
import com.agenticsystemdesign.exceptionhandlingrecovery.run.Run;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The model's part: it reads what a request needs, as ticks on our list. It never sees a supplier or a failure, so
 * neither can sway it, and it has no say in what happens next. The prompts were probed as they stand here.
 */
@Component
public class Organiser {

    private static final String SYSTEM = "You help Hartwell Days Out plan days out. Every day out needs a hall, "
            + "a coach and a lunch. You read what a request needs; our system finds the suppliers and makes the "
            + "bookings.";

    private final ModelGateway gateway;
    private final JsonMapper json;

    public Organiser(ModelGateway gateway, JsonMapper json) {
        this.gateway = gateway;
        this.json = json;
    }

    /**
     * One question about one need. No answer, or no usable one, comes back as {@code failed}.
     *
     * @throws ModelException only of kind {@code CANCELLED}: this process is going down, which says nothing about the
     *                        model or the request
     */
    public Needs read(Run run, Need need, PlanRequest request) {
        Map<Requirement, String> ticked = null;
        try {
            ticked = ticked(need, gateway.complete(run, new ModelRequest("read",
                    List.of(Message.system(SYSTEM), Message.user(question(need, request))), null, 300, false,
                    schema(need), 0.0)));
        } catch (ModelException | LimitException e) { // the trace says which, and why
            if (e instanceof ModelException failure && failure.kind() == ModelException.Kind.CANCELLED) {
                throw e;
            }
        }
        return new Needs(need, ticked == null ? Map.of() : ticked, ticked == null, run.totals().calls(),
                run.totals().costUsd(), run.trace());
    }

    /** The reply of the agent without the pattern, written from its notes. */
    public String reply(Run run, PlanRequest request, List<String> notes) {
        String prompt = head(request) + "What happened:\n" + notes.stream().map(note -> "- " + note + "\n")
                .collect(Collectors.joining()) + "\nWrite the reply to the customer in two or three short sentences. "
                + "Begin with what is booked for them now, if anything. Say only what is true.";
        return gateway.complete(run, new ModelRequest("reply", List.of(Message.system(SYSTEM), Message.user(prompt)),
                null, 200, false, null, 0.0)).content();
    }

    private static String head(PlanRequest request) {
        return "The request: %s, %d people. \"%s\"\n\n".formatted(request.when(), request.people(), request.wishes());
    }

    private static String question(Need need, PlanRequest request) {
        List<Requirement> list = Requirement.of(need);
        return head(request) + "What does this request need from the " + need.label() + "? Go through this list:\n"
                + list.stream().map(item -> "- " + item + ": " + item.forWhom()).collect(Collectors.joining("\n"))
                + """


                For each one:
                - "says": the words in the request that ask for it, or "nothing".
                - "needed": true only if the request asks for it or somebody in the group can't do without it.
                Answer with JSON only: {"""
                + list.stream().map(item -> "\"" + item + "\": {\"says\": \"...\", \"needed\": true or false}")
                .collect(Collectors.joining(", ")) + "}";
    }

    /** Every item on the list, each with the evidence before the verdict. */
    private JsonNode schema(Need need) {
        List<Requirement> list = Requirement.of(need);
        return json.readTree("{\"type\": \"object\", \"properties\": {"
                + list.stream().map(item -> "\"" + item + """
                ": {"type": "object", "properties": {"says": {"type": "string"}, "needed": {"type": "boolean"}},
                 "required": ["says", "needed"]}""").collect(Collectors.joining(", "))
                + "}, \"required\": "
                + list.stream().map(item -> "\"" + item + "\"").collect(Collectors.joining(", ", "[", "]")) + "}");
    }

    /** The ticked items, or null if the answer is cut off, isn't JSON or leaves an item out. */
    private Map<Requirement, String> ticked(Need need, ModelResponse reply) {
        if (reply.finishReason() != FinishReason.STOP) {
            return null;
        }
        Map<Requirement, String> says = new EnumMap<>(Requirement.class);
        try {
            JsonNode answer = json.readTree(reply.content());
            for (Requirement requirement : Requirement.of(need)) {
                JsonNode item = answer.path(requirement.name());
                if (!item.path("needed").isBoolean() || !item.path("says").isString()) {
                    return null; // a missing item isn't a "no"
                }
                if (item.path("needed").booleanValue()) {
                    says.put(requirement, item.path("says").stringValue());
                }
            }
        } catch (JacksonException e) {
            return null;
        }
        return says;
    }
}
