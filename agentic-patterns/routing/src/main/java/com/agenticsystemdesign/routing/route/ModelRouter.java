package com.agenticsystemdesign.routing.route;

import com.agenticsystemdesign.routing.gateway.ModelException;
import com.agenticsystemdesign.routing.gateway.ModelGateway;
import com.agenticsystemdesign.routing.route.RouteDecision.Why;
import com.agenticsystemdesign.routing.run.LimitException;
import com.agenticsystemdesign.routing.run.Run;

/**
 * Asks the model once. When that fails there is no second question and no favourite route to fall back on: the member
 * is asked, and the member always knows.
 */
public final class ModelRouter {

    private final ModelGateway gateway;
    private final RoutePrompt prompt;

    public ModelRouter(ModelGateway gateway, RoutePrompt prompt) {
        this.gateway = gateway;
        this.prompt = prompt;
    }

    public RouteDecision route(Run run, String message, boolean forced) {
        try {
            String answer = gateway.complete(run, prompt.request(message, forced)).content();
            return forced ? prompt.decideForced(answer) : prompt.decide(answer);
        } catch (ModelException | LimitException e) { // the run's trace says which
            return prompt.askAboutAll(Why.NO_ANSWER);
        }
    }
}
