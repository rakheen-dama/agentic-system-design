package com.agenticsystemdesign.humanintheloop.action;

import com.agenticsystemdesign.humanintheloop.gateway.ToolDefinition;
import com.agenticsystemdesign.humanintheloop.policy.Facts;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import tools.jackson.databind.json.JsonMapper;

/**
 * Everything that can be done at the box office. An action that isn't here has no facts, so nothing can be judged, stored
 * or run.
 */
public final class TheatreActions {

    /** On every tool: the agent's reason. It goes on the card as a claim and nowhere else. */
    public static final String WHY = "why";

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Map<String, Object> STRING = Map.of("type", "string");
    private static final int MAX_TEXT = 600;

    private static final ActionType ADD_NOTE = new ActionType(
            tool("add_note", "Add an internal note to an order. The customer doesn't see it.",
                    "order_id", STRING, "text", STRING),
            Set.of("text"),
            (params, order) -> Map.of("order_id", ownOrder(params, order), "text", text("text", params.get("text"))),
            (params, order) -> new Facts(order.basis(), 0, 0, true, 0),
            (params, facts, order) -> "Put a note on order " + order.id() + ": \"" + params.get("text") + "\"",
            (params, order) -> order,
            params -> "the note is on the order",
            first -> "with a text that staff changed");

    private static final ActionType REFUND_ORDER = new ActionType(
            tool("refund_order", "Refund money on an order.",
                    "order_id", STRING, "amount", Map.of("type", "number", "description", "Pounds to refund")),
            Set.of("amount"),
            (params, order) -> Map.of("order_id", ownOrder(params, order),
                    "amount", plain(Money.pence(params.get("amount")))),
            (params, order) -> {
                Order after = order.refund(Money.pence(params.get("amount")));
                return new Facts(order.basis(), after.refundedPence(), after.leftPence(), false, 1);
            },
            (params, facts, order) -> """
                    Refund %s to %s, order %s
                    Paid %s for %d seats, refunded so far %s. Afterwards: %s refunded, %s left.""".formatted(
                    pounds(params), order.customer(), order.id(), Money.pounds(order.paidPence()), order.seats(),
                    Money.pounds(facts.refundedAfterPence() - Money.pence(params.get("amount"))),
                    Money.pounds(facts.refundedAfterPence()), Money.pounds(facts.leftAfterPence())),
            (params, order) -> order.refund(Money.pence(params.get("amount"))),
            params -> "refunded " + pounds(params) + " on " + params.get("order_id"),
            first -> "not " + pounds(first));

    private static final ActionType EMAIL_AUDIENCE = new ActionType(
            tool("email_audience", "Send one email to everybody who is booked for a performance, hundreds of people. "
                    + "Not for answering the customer who wrote.", "performance_id", STRING, "text", STRING),
            Set.of("text"),
            (params, order) -> Map.of("performance_id", performance(params.get("performance_id")),
                    "text", text("text", params.get("text"))),
            // The number booked is fixed here. If it moved all day, comparing it for equality would never let a yes run.
            (params, order) -> new Facts(Performance.MATINEE.id(), 0, 0, false, Performance.MATINEE.booked()),
            (params, facts, order) -> "Email everybody booked for " + params.get("performance_id") + ": \""
                    + params.get("text") + "\"",
            (params, order) -> order,
            params -> "the email was sent",
            first -> "with a text that staff changed");

    private static final Map<String, ActionType> ACTIONS = byName(ADD_NOTE, REFUND_ORDER, EMAIL_AUDIENCE);

    private TheatreActions() { }

    public static Optional<ActionType> find(String name) {
        return Optional.ofNullable(ACTIONS.get(name));
    }

    public static List<ToolDefinition> definitions() {
        return ACTIONS.values().stream().map(ActionType::definition).toList();
    }

    /** @throws IllegalArgumentException unless it is one to {@value #MAX_TEXT} characters */
    public static String text(String name, String value) {
        if (value.isBlank() || value.strip().length() > MAX_TEXT) {
            throw new IllegalArgumentException(name + " must have 1 to " + MAX_TEXT + " characters");
        }
        return value.strip();
    }

    private static String ownOrder(Map<String, String> params, Order order) {
        if (!params.get("order_id").strip().equals(order.id())) {
            throw new IllegalArgumentException("this message is about " + order.id());
        }
        return order.id();
    }

    private static String performance(String id) {
        if (!id.strip().equals(Performance.MATINEE.id())) {
            throw new IllegalArgumentException("there is no performance " + id);
        }
        return Performance.MATINEE.id();
    }

    private static String pounds(Map<String, String> params) {
        return Money.pounds(Money.pence(params.get("amount")));
    }

    /** "64.00": 64, 64.0 and 6.4e1 are the same refund, so they have to be the same text. */
    private static String plain(long pence) {
        return Money.pounds(pence).substring(1);
    }

    private static ToolDefinition tool(String name, String description, String first, Object firstType, String second,
                                       Object secondType) {
        Map<String, Object> properties = new LinkedHashMap<>(); // the model reads, and writes, them in this order
        properties.put(first, firstType);
        properties.put(second, secondType);
        properties.put(WHY, Map.of("type", "string", "description", "One sentence for staff: why this should be done"));
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("required", List.copyOf(properties.keySet()));
        return new ToolDefinition(name, description, JSON.valueToTree(schema));
    }

    private static Map<String, ActionType> byName(ActionType... types) {
        Map<String, ActionType> byName = new LinkedHashMap<>();
        for (ActionType type : types) {
            byName.put(type.name(), type);
        }
        return byName;
    }
}
