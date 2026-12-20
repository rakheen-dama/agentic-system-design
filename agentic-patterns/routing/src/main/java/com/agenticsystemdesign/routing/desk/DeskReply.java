package com.agenticsystemdesign.routing.desk;

import com.agenticsystemdesign.routing.route.RouteDecision.By;
import java.util.List;

/**
 * What the member gets back.
 *
 * @param route   the route that handled it, or null for a question
 * @param options for a question: the routes to pick from, sent back as {@code choice}
 * @param changes what really changed, from the tools' results; the text is the model's and may claim more or less
 */
public record DeskReply(String runId, Kind kind, String route, By by, String text, List<Option> options,
                        List<String> changes, int modelCalls, double costUsd) {

    public enum Kind {
        ANSWERED,
        /** Nobody was sent to work: the member has to say which route they mean. */
        QUESTION,
        /** The handler ran into a limit or an outage. {@code changes} still lists what it did before that. */
        STOPPED
    }

    public record Option(String id, String label) { }
}
