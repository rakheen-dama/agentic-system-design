package com.agenticsystemdesign.codeexecution.tools;

import com.agenticsystemdesign.codeexecution.shop.Customer;
import com.agenticsystemdesign.codeexecution.shop.Delivery;
import com.agenticsystemdesign.codeexecution.shop.Refusal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/**
 * The only way to the tools, for one run: a program's request and a model's tool call are checked, answered and counted
 * alike. A refusal is our own sentence and never repeats what was asked.
 */
public class Door {

    /** One of the two is there. */
    public record Reply(Object result, String refused) { }

    private final List<Tool> tools;
    private final Set<Integer> deliveries = new HashSet<>();
    private final Set<String> customers = new HashSet<>();
    private final List<String> refusals = new ArrayList<>();
    private int calls;

    public Door(List<Tool> tools) {
        this.tools = tools;
    }

    public synchronized Reply call(String name, JsonNode arguments) {
        calls++;
        try {
            Object result = answer(name, arguments);
            count(result);
            return new Reply(result, null);
        } catch (Refusal e) {
            refusals.add(e.getMessage());
            return new Reply(null, e.getMessage());
        }
    }

    private Object answer(String name, JsonNode arguments) {
        Tool tool = tools.stream().filter(one -> one.name().equals(name)).findFirst()
                .orElseThrow(() -> new Refusal("there is no such tool"));
        Map<String, String> given = new HashMap<>();
        for (Tool.Parameter p : tool.parameters()) {
            JsonNode value = arguments == null ? null : arguments.get(p.name());
            if (value == null || !value.isString() || !p.format().fits(value.asString())) {
                throw new Refusal(p.name() + " must be " + p.format().words);
            }
            given.put(p.name(), value.asString());
        }
        if (arguments != null && arguments.size() > given.size()) {
            throw new Refusal(tool.name() + " takes " + String.join(" and ", tool.parameters().stream()
                    .map(Tool.Parameter::name).toList()) + ", and nothing else");
        }
        return tool.work().apply(given);
    }

    private void count(Object result) {
        switch (result) {
            case Delivery delivery -> deliveries.add(delivery.id());
            case Customer customer -> customers.add(customer.id());
            case List<?> rows -> rows.forEach(this::count);
            default -> throw new IllegalStateException("nobody counts a " + result.getClass().getSimpleName());
        }
    }

    public synchronized Reads reads() {
        return new Reads(calls, deliveries.size(), customers.size(), refusals);
    }
}
