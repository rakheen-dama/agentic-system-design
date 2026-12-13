package com.agenticsystemdesign.supportagent.conversation;

import com.agenticsystemdesign.supportagent.resolution.ActionStatus;
import java.util.Collection;
import java.util.Optional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The rules around the router model. Pure.
 *
 * <p>The router only saves money: it sends ordinary questions to the cheap route (thinking off). It is not trusted with
 * safety: the cheap route has no write tools ({@link ToolGate}), so its worst mistake costs a missed action, never a
 * wrong one. Two rules keep even that rare: a case with a refund in progress always takes the strong route, and a
 * reply that doesn't parse takes the strong route too.
 */
public final class RouteRules {

    public static final String SCHEMA = """
            {"type":"object","properties":{
              "route":{"type":"string","enum":["CHEAP","STRONG"]},
              "reason":{"type":"string"}},
             "required":["route","reason"]}""";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private RouteRules() {
    }

    public record Choice(Route route, String reason) { }

    /** STRONG when an action on the case is checked or still open: its next step may need a write tool. */
    public static Optional<Route> forced(Collection<ActionStatus> statuses) {
        boolean inProgress = statuses.stream().anyMatch(s -> s == ActionStatus.CHECKED || ActionStatus.OPEN.contains(s));
        return inProgress ? Optional.of(Route.STRONG) : Optional.empty();
    }

    /** The router's JSON reply; anything unparseable is STRONG (fail safe: more able, never less safe). */
    public static Choice parse(String reply) {
        try {
            JsonNode node = JSON.readTree(reply);
            Route route = Route.valueOf(node.path("route").asString());
            return new Choice(route, node.path("reason").asString(""));
        } catch (RuntimeException e) {
            return new Choice(Route.STRONG, "router reply unreadable, strong route by default");
        }
    }
}
