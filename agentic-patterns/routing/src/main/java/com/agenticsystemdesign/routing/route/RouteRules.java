package com.agenticsystemdesign.routing.route;

import java.util.List;
import java.util.Optional;

/** The part of routing that needs no model: messages so plain that a pattern accounts for every word of them. */
public final class RouteRules {

    private final RouteRegistry registry;

    public RouteRules(RouteRegistry registry) {
        this.registry = registry;
    }

    /**
     * The route whose rule matches the whole message, if exactly one does. Finding a rule somewhere inside the message
     * isn't enough: "Don't cancel RM-118" contains a perfect cancellation.
     */
    public Optional<Route> claim(String message) {
        List<Route> claims = registry.all().stream()
                .filter(route -> route.rule() != null && route.rule().matcher(message.strip()).matches()).toList();
        return claims.size() == 1 ? Optional.of(claims.getFirst()) : Optional.empty();
    }
}
