package com.agenticsystemdesign.routing.desk;

import com.agenticsystemdesign.routing.desk.DeskReply.Kind;
import com.agenticsystemdesign.routing.desk.DeskReply.Option;
import com.agenticsystemdesign.routing.gateway.ModelGateway;
import com.agenticsystemdesign.routing.route.ModelRouter;
import com.agenticsystemdesign.routing.route.Route;
import com.agenticsystemdesign.routing.route.RouteDecision;
import com.agenticsystemdesign.routing.route.RouteDecision.By;
import com.agenticsystemdesign.routing.route.RouteDecision.Clarify;
import com.agenticsystemdesign.routing.route.RouteDecision.Dispatch;
import com.agenticsystemdesign.routing.route.RouteDecision.Why;
import com.agenticsystemdesign.routing.route.RoutePrompt;
import com.agenticsystemdesign.routing.route.RouteRegistry;
import com.agenticsystemdesign.routing.route.RouteRules;
import com.agenticsystemdesign.routing.run.Run;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Takes a member's message, finds the one route it is for, and hands it over. If there isn't exactly one, it asks. */
@Component
public class FrontDesk {

    private final RouteRegistry registry;
    private final RouteRules rules;
    private final ModelRouter router;
    private final RouteHandler handler;

    public FrontDesk(RouteRegistry registry, ModelGateway gateway, RouteHandler handler) {
        this.registry = registry;
        this.rules = new RouteRules(registry);
        this.router = new ModelRouter(gateway, new RoutePrompt(registry));
        this.handler = handler;
    }

    /**
     * Cheapest and surest first: the member's own pick, then a rule, then the model.
     *
     * @param choice the route the member picked after a question, or null
     * @param forced the baseline without the pattern: the model has to name exactly one route
     * @throws IllegalArgumentException when {@code choice} isn't a route
     */
    public RouteDecision decide(Run run, String message, String choice, boolean forced) {
        RouteDecision decision;
        if (choice != null) {
            decision = new Dispatch(registry.find(choice)
                    .orElseThrow(() -> new IllegalArgumentException("there is no route " + choice)), By.MEMBER);
        } else {
            decision = rules.claim(message).<RouteDecision>map(route -> new Dispatch(route, By.RULE))
                    .orElseGet(() -> router.route(run, message, forced));
        }
        run.record("ROUTE", switch (decision) {
            case Dispatch to -> Map.of("route", to.route().id(), "by", to.by().name());
            case Clarify ask -> Map.of("ask", ask.options().stream().map(Route::id).toList(), "why", ask.why().name());
        });
        return decision;
    }

    public DeskReply answer(Run run, String member, String message, String choice, boolean forced) {
        return switch (decide(run, message, choice, forced)) {
            case Dispatch to -> {
                RouteHandler.Handled handled = handler.handle(run, member, message, to.route());
                yield reply(run, handled.stopped() ? Kind.STOPPED : Kind.ANSWERED, to.route().id(), to.by(),
                        handled.text(), List.of(), handled.changes());
            }
            case Clarify ask -> reply(run, Kind.QUESTION, null, null, question(ask),
                    ask.options().stream().map(route -> new Option(route.id(), route.label())).toList(), List.of());
        };
    }

    /** The words are ours, but the model chose the options: it may have missed the right one, so there is a way out. */
    private static String question(Clarify ask) {
        List<String> labels = ask.options().stream().map(Route::label).toList();
        String last = labels.getLast();
        List<String> others = labels.subList(0, labels.size() - 1);
        return ask.why() == Why.SEVERAL_FIT
                ? "Is this about " + String.join(", ", others) + " or " + last + "? If not, please put it another way."
                : "I can help with " + String.join("; ", others) + "; or " + last + ". Which is it?";
    }

    private static DeskReply reply(Run run, Kind kind, String route, By by, String text, List<Option> options,
                                   List<String> changes) {
        Run.Totals totals = run.totals();
        return new DeskReply(run.id(), kind, route, by, text, options, changes, totals.calls(), totals.costUsd());
    }
}
