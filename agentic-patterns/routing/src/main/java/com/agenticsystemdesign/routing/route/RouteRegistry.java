package com.agenticsystemdesign.routing.route;

import java.util.List;
import java.util.Optional;

/** Every route there is, in the order members see them. Nothing outside this list can be dispatched to. */
public final class RouteRegistry {

    private final List<Route> routes;

    /** @throws IllegalArgumentException when two routes share an id, or two tools of one route share a name */
    public RouteRegistry(List<Route> routes) {
        requireDistinct("route", routes.stream().map(Route::id).toList());
        routes.forEach(route -> requireDistinct("tool in " + route.id(),
                route.tools().stream().map(Tool::name).toList()));
        this.routes = List.copyOf(routes);
    }

    public List<Route> all() {
        return routes;
    }

    public Optional<Route> find(String id) {
        return routes.stream().filter(route -> route.id().equals(id)).findFirst();
    }

    private static void requireDistinct(String what, List<String> names) {
        if (names.stream().distinct().count() != names.size()) {
            throw new IllegalArgumentException("every " + what + " needs a name of its own: " + names);
        }
    }
}
