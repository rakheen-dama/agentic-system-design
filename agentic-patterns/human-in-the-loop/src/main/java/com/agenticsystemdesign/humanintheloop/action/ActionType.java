package com.agenticsystemdesign.humanintheloop.action;

import com.agenticsystemdesign.humanintheloop.gateway.ToolDefinition;
import com.agenticsystemdesign.humanintheloop.policy.Facts;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * One kind of action, written down as data. Every part is required, so an action without facts to judge it by doesn't
 * compile. The model is shown the {@code definition} and nothing else: it can describe an action, not carry it out.
 *
 * @param definition the tool as the model sees it
 * @param editable   the parameters a person may change; what the action is and whom it is for aren't among them
 * @param validate   the parameters in their one canonical form, or an IllegalArgumentException that says what is wrong
 * @param facts      what the action would do to this order, for the policy
 * @param describe   the card's first line, and a second one if there is money to explain
 * @param apply      the order afterwards; an action whose only effect is its record returns the order as it is
 * @param done       what happened, for the agent: "refunded £64.00 on BW-3107"
 * @param instead    says how it differs from these, the first parameters: "not £192.00"
 */
public record ActionType(ToolDefinition definition, Set<String> editable,
                         BiFunction<Map<String, String>, Order, Map<String, String>> validate,
                         BiFunction<Map<String, String>, Order, Facts> facts,
                         Describe describe,
                         BiFunction<Map<String, String>, Order, Order> apply,
                         Function<Map<String, String>, String> done,
                         Function<Map<String, String>, String> instead) {

    /** From the parameters and the facts they were judged on, so the card shows what the policy saw. */
    public interface Describe {
        String of(Map<String, String> params, Facts facts, Order order);
    }

    public String name() {
        return definition.name();
    }
}
