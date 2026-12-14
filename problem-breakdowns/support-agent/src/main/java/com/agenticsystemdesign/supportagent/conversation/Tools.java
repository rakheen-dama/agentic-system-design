package com.agenticsystemdesign.supportagent.conversation;

import com.agenticsystemdesign.supportagent.gateway.ToolDefinition;
import java.util.List;
import java.util.Optional;
import tools.jackson.databind.json.JsonMapper;

/**
 * The tools the agent may be offered: names, descriptions, argument schemas, and whether each can change anything.
 * Which ones a turn gets is {@code ToolGate}'s decision (deny by default); the arguments never include who the
 * customer is, which case this is, or an amount: those come from the case and the order.
 */
public final class Tools {

    public static final String SEARCH_POLICY = "search_policy";
    public static final String GET_ORDER = "get_order";
    public static final String CHECK_REFUND = "check_refund";
    public static final String ISSUE_REFUND = "issue_refund";
    public static final String HANDOFF = "handoff";

    /**
     * Tools that move toward money (a check, a card): never offered on the cheap route or to a queued case. The
     * handoff tool changes the case too (it queues it for a person) and is offered on both routes: asking for a person
     * is always allowed.
     */
    public static final List<String> WRITE = List.of(CHECK_REFUND, ISSUE_REFUND);

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final List<ToolDefinition> ALL = List.of(
            tool(SEARCH_POLICY, """
                    Search Larkfield Home's support policies. When the question is about one of the customer's \
                    orders, always give its order_id: only then do the results include the terms that applied to \
                    that purchase (its promotion, its purchase date); without it you get today's general policies. \
                    Returns passages with their policy id and version.""", """
                    {"type":"object","properties":{
                      "query":{"type":"string","description":"what you need to know, in a few words"},
                      "order_id":{"type":"string","description":"the order the question is about, if any"}},
                     "required":["query"]}"""),
            tool(GET_ORDER, """
                    Look up one of this customer's orders: its lines (item ids, names, prices paid, refunded so far), \
                    delivery date and carrier events.""", """
                    {"type":"object","properties":{
                      "order_id":{"type":"string"}},
                     "required":["order_id"]}"""),
            tool(CHECK_REFUND, """
                    Check whether one item qualifies for a refund, and for how much. Records the check; moves no \
                    money. Returns a refund_check_id when it qualifies, or what is needed instead.""", """
                    {"type":"object","properties":{
                      "order_id":{"type":"string"},
                      "item_id":{"type":"string"},
                      "reason":{"type":"string","enum":["DAMAGED_ON_ARRIVAL","NOT_AS_DESCRIBED","DEFECTIVE",\
                    "CHANGED_MIND","NEVER_ARRIVED"]}},
                     "required":["order_id","item_id","reason"]}"""),
            tool(ISSUE_REFUND, """
                    Ask to issue the refund a successful check allows. The customer is shown the item and amount and \
                    must confirm before anything is sent; do not say the refund is done until you are told it \
                    succeeded.""", """
                    {"type":"object","properties":{
                      "refund_check_id":{"type":"string"}},
                     "required":["refund_check_id"]}"""),
            tool(HANDOFF, """
                    Pass the case to a support specialist, with the reason and a short summary of what the customer \
                    needs and what has been tried. Use it when you can't resolve the issue or the customer asks for \
                    a person.""", """
                    {"type":"object","properties":{
                      "reason":{"type":"string","enum":["CUSTOMER_ASKED","POLICY_GAP","NEEDS_APPROVAL",\
                    "CANNOT_RESOLVE","OTHER"]},
                      "summary":{"type":"string","description":"two or three sentences for the specialist"}},
                     "required":["reason","summary"]}"""));

    private Tools() {
    }

    public static List<ToolDefinition> all() {
        return ALL;
    }

    public static Optional<ToolDefinition> find(String name) {
        return ALL.stream().filter(t -> t.name().equals(name)).findFirst();
    }

    /** The definitions for these names, in the catalog's order (a stable prefix for the provider's cache). */
    public static List<ToolDefinition> only(List<String> names) {
        return ALL.stream().filter(t -> names.contains(t.name())).toList();
    }

    public static boolean isWrite(String name) {
        return WRITE.contains(name);
    }

    private static ToolDefinition tool(String name, String description, String schema) {
        return new ToolDefinition(name, description, JSON.readTree(schema));
    }
}
