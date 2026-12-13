package com.agenticsystemdesign.supportagent.conversation;

import com.agenticsystemdesign.supportagent.cases.CaseEvent;
import com.agenticsystemdesign.supportagent.cases.CaseEventLog;
import com.agenticsystemdesign.supportagent.cases.EventType;
import com.agenticsystemdesign.supportagent.conversation.CaseActivities.RouteDecision;
import com.agenticsystemdesign.supportagent.conversation.CaseActivities.TurnRef;
import com.agenticsystemdesign.supportagent.gateway.Message;
import com.agenticsystemdesign.supportagent.gateway.ModelGateway;
import com.agenticsystemdesign.supportagent.gateway.ModelRequest;
import com.agenticsystemdesign.supportagent.resolution.ActionView;
import com.agenticsystemdesign.supportagent.resolution.Resolution;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Picks a turn's route (the {@code route} activity): {@link RouteRules} first (a refund in progress forces STRONG),
 * then a small router call on the new message, thinking off. Any failure of the router is STRONG.
 */
@Component
class Router {

    private static final int MAX_TOKENS = 120;

    private final Resolution resolution;
    private final CaseEventLog log;
    private final ModelGateway gateway;
    private final JsonMapper json;

    Router(Resolution resolution, CaseEventLog log, ModelGateway gateway, JsonMapper json) {
        this.resolution = resolution;
        this.log = log;
        this.gateway = gateway;
        this.json = json;
    }

    RouteDecision route(TurnRef turn) {
        List<ActionView> actions = resolution.forCase(turn.caseId());
        Optional<Route> forced = RouteRules.forced(actions.stream().map(ActionView::status).toList());
        if (forced.isPresent()) {
            return new RouteDecision(forced.get(), "a refund on this case is in progress", true);
        }
        List<CaseEvent> messages = log.after(turn.caseId(), 0, false).stream()
                .filter(e -> e.type() == EventType.CUSTOMER_MESSAGE).toList();
        String latest = messages.isEmpty() ? "" : messages.getLast().payload().path("text").asString();
        String context = "Customer message: " + latest + "\nEarlier customer messages on this case: "
                + (Math.max(0, messages.size() - 1)) + ". Refund checks on this case: " + actions.size() + ".";
        try {
            var reply = gateway.complete(new ModelRequest(turn.caseId(), turn.caseId(), turn.turn(), 0, "router", null,
                    List.of(Message.system(Prompts.ROUTER), Message.user(context)), List.of(), MAX_TOKENS, false,
                    json.readTree(RouteRules.SCHEMA), 0.0));
            RouteRules.Choice choice = RouteRules.parse(reply.content());
            return new RouteDecision(choice.route(), choice.reason(), false);
        } catch (RuntimeException e) { // budget, window, provider: the strong route still works, with every guard
            return new RouteDecision(Route.STRONG, "router unavailable: " + e.getMessage(), false);
        }
    }
}
