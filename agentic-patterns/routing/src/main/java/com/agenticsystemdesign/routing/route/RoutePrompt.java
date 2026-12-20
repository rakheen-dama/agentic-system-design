package com.agenticsystemdesign.routing.route;

import com.agenticsystemdesign.routing.gateway.Message;
import com.agenticsystemdesign.routing.gateway.ModelRequest;
import com.agenticsystemdesign.routing.route.RouteDecision.By;
import com.agenticsystemdesign.routing.route.RouteDecision.Clarify;
import com.agenticsystemdesign.routing.route.RouteDecision.Dispatch;
import com.agenticsystemdesign.routing.route.RouteDecision.Why;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * What the router asks the model, and what code makes of the answer.
 *
 * <p>The question is "which teams could this be for?", never "are you sure?". Listing is something a small model does
 * well, and the list shows an ambiguity that a single choice would hide. The forced question is the baseline: the same
 * teams and examples, but one answer.
 */
public final class RoutePrompt {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final String ASK = """
            List every team this message could be for.
            - If it clearly belongs to one team, list only that team.
            - If it doesn't say whether it means a class or a room, list both. A day, or a word like "booking", \
            "session" or "slot", doesn't say which.
            - If no team handles it, return an empty list.
            Answer with JSON only: {"candidates": [...]}""";

    private static final String FORCED = """
            Pick the one team this message is for. Answer with JSON only: {"choice": ...}""";

    private final RouteRegistry registry;

    public RoutePrompt(RouteRegistry registry) {
        this.registry = registry;
    }

    public ModelRequest request(String message, boolean forced) {
        String system = "You sort messages for Tidewell Leisure Centre's help desk. The teams:\n" + teams()
                + (forced ? FORCED : ASK);
        return new ModelRequest("router", List.of(Message.system(system), Message.user(message)), List.of(), 100,
                false, forced ? choiceSchema() : candidatesSchema(), 0.0);
    }

    private String teams() {
        return registry.all().stream().map(route -> "- %s: %s. e.g. %s\n".formatted(route.id(), route.goal(),
                route.examples().stream().map(example -> '"' + example + '"').collect(Collectors.joining("; "))))
                .collect(Collectors.joining());
    }

    private JsonNode candidatesSchema() {
        return schema("candidates", Map.of("type", "array", "items", routeId()));
    }

    private JsonNode choiceSchema() {
        return schema("choice", routeId());
    }

    /** With constrained decoding, the model can't write the id of a route that doesn't exist. */
    private Map<String, Object> routeId() {
        return Map.of("type", "string", "enum", registry.all().stream().map(Route::id).toList());
    }

    private static JsonNode schema(String field, Map<String, Object> type) {
        return JSON.valueToTree(Map.of("type", "object", "properties", Map.of(field, type),
                "required", List.of(field)));
    }

    /** Exactly one route that exists is a dispatch. Everything else is a question. */
    public RouteDecision decide(String answer) {
        JsonNode candidates = read(answer).path("candidates");
        if (!candidates.isArray()) {
            return askAboutAll(Why.UNUSABLE_ANSWER);
        }
        Set<Route> routes = new LinkedHashSet<>(); // a route named twice is still one route
        for (JsonNode candidate : candidates) {
            Optional<Route> route = registry.find(candidate.asString(""));
            if (route.isEmpty()) { // not every provider constrains its output
                return askAboutAll(Why.UNUSABLE_ANSWER);
            }
            routes.add(route.get());
        }
        return switch (routes.size()) {
            case 0 -> askAboutAll(Why.NONE_FITS);
            case 1 -> new Dispatch(routes.iterator().next(), By.MODEL);
            default -> new Clarify(List.copyOf(routes), Why.SEVERAL_FIT);
        };
    }

    /** The baseline: the one route the model picked. It wasn't given a way to say "it could be two". */
    public RouteDecision decideForced(String answer) {
        return registry.find(read(answer).path("choice").asString(""))
                .<RouteDecision>map(route -> new Dispatch(route, By.MODEL))
                .orElseGet(() -> askAboutAll(Why.UNUSABLE_ANSWER));
    }

    Clarify askAboutAll(Why why) {
        return new Clarify(registry.all(), why);
    }

    private static JsonNode read(String answer) {
        try {
            return JSON.readTree(answer);
        } catch (JacksonException e) { // cut off, or not JSON at all
            return JSON.missingNode();
        }
    }
}
