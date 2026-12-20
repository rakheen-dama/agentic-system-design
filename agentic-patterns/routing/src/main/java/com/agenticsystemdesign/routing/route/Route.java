package com.agenticsystemdesign.routing.route;

import java.util.List;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * One specialised handler, written down as data. The router reads the first half, the handler works from the second.
 *
 * @param label           what members read, as in "Is this about your class bookings or your room hire?"
 * @param goal            what the route is for, told to the router next to its id
 * @param examples        messages that clearly belong here
 * @param rule            claims a message without a model, or null
 * @param instructions    the handler's system prompt
 * @param facts           what this route knows about a member, added to the prompt; only records of its own kind
 * @param tools           everything the handler can do: a tool that isn't here doesn't exist for it
 * @param think           whether the handler may reason before it answers
 * @param maxOutputTokens the handler's reply limit, reasoning included
 */
public record Route(String id, String label, String goal, List<String> examples, Pattern rule, String instructions,
                    Function<String, String> facts, List<Tool> tools, boolean think, int maxOutputTokens) {

    public Route {
        examples = List.copyOf(examples);
        tools = List.copyOf(tools);
    }

    public boolean canWrite() {
        return tools.stream().anyMatch(Tool::writes);
    }
}
