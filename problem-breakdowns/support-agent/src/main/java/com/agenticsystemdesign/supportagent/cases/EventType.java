package com.agenticsystemdesign.supportagent.cases;

/**
 * The kinds of case event, their wire names (the {@code type} column and the SSE {@code event:} field), and who
 * sees them. Payloads are JSON objects with snake_case fields:
 * <ul>
 *   <li>{@code customer.message}: text, client_message_id</li>
 *   <li>{@code agent.message}: text, turn, route</li>
 *   <li>{@code rep.message}: text, rep_id</li>
 *   <li>{@code system.notice}: code, text (written by the harness, never the model: queue status, limits)</li>
 *   <li>{@code evidence.filed}: evidence_id, order_id, item_id, text</li>
 *   <li>{@code action.updated}: action_id, status, order_id, item_id, item_name, amount_usd, binding_hash, detail</li>
 *   <li>{@code owner.changed}: owner, rep_id</li>
 *   <li>{@code tool.request}: turn, step, call_id, tool, arguments (raw text as the model wrote it)</li>
 *   <li>{@code tool.result}: turn, step, call_id, tool, status (OK | ERROR | REFUSED), content</li>
 *   <li>{@code context.compacted}: through_seq, record (items_in_question, customer_constraints, verified_facts,
 *       open_questions)</li>
 *   <li>{@code turn.ended}: turn, outcome, steps, route</li>
 * </ul>
 */
public enum EventType {
    CUSTOMER_MESSAGE("customer.message", Visibility.CUSTOMER),
    AGENT_MESSAGE("agent.message", Visibility.CUSTOMER),
    REP_MESSAGE("rep.message", Visibility.CUSTOMER),
    SYSTEM_NOTICE("system.notice", Visibility.CUSTOMER),
    EVIDENCE_FILED("evidence.filed", Visibility.CUSTOMER),
    ACTION_UPDATED("action.updated", Visibility.CUSTOMER),
    OWNER_CHANGED("owner.changed", Visibility.CUSTOMER),
    TOOL_REQUEST("tool.request", Visibility.INTERNAL),
    TOOL_RESULT("tool.result", Visibility.INTERNAL),
    CONTEXT_COMPACTED("context.compacted", Visibility.INTERNAL),
    TURN_ENDED("turn.ended", Visibility.INTERNAL);

    private final String wire;
    private final Visibility visibility;

    EventType(String wire, Visibility visibility) {
        this.wire = wire;
        this.visibility = visibility;
    }

    public String wire() {
        return wire;
    }

    public Visibility visibility() {
        return visibility;
    }

    public static EventType ofWire(String wire) {
        for (EventType t : values()) {
            if (t.wire.equals(wire)) {
                return t;
            }
        }
        throw new IllegalArgumentException("unknown event type " + wire);
    }

    /** CUSTOMER events go to the customer's stream; INTERNAL ones only to reps and the model's context. */
    public enum Visibility { CUSTOMER, INTERNAL }
}
