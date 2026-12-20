package com.agenticsystemdesign.routing.route;

import java.util.List;

/**
 * What code concluded about a message: one route, or a question. There is no third case and no default route, so every
 * caller has to deal with "we don't know".
 */
public sealed interface RouteDecision {

    record Dispatch(Route route, By by) implements RouteDecision { }

    /** Carries no handler to run, only what to ask about. */
    record Clarify(List<Route> options, Why why) implements RouteDecision { }

    /** Who decided: the member picked the route, a rule claimed the message, or the model named one route. */
    enum By { MEMBER, RULE, MODEL }

    enum Why {
        /** The model listed two or more routes: the options are those. */
        SEVERAL_FIT,
        /** The model listed none. */
        NONE_FITS,
        /** It answered, but not with routes we know. */
        UNUSABLE_ANSWER,
        /** It is down, or the run can't afford the call. */
        NO_ANSWER
    }
}
