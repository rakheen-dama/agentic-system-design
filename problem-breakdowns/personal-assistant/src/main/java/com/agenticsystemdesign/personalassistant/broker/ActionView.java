package com.agenticsystemdesign.personalassistant.broker;

import java.util.List;

/**
 * An action as the broker holds it: what the approval card shows, what a task is told. Strings only (it crosses
 * Temporal: workflow history holds it).
 *
 * @param paramsJson  the exact parameters that will be sent (recipient, subject, body; venue, day, time, party)
 * @param warnings    things the card should point out ("a recipient you have never written to")
 * @param bindingHash SHA-256 over kind + parameters: the approval names it, and execution checks it
 * @param resultJson  what happened (a message id, a booking confirmation), or why it is UNKNOWN / FAILED; null before
 */
public record ActionView(String actionId, String taskId, String callId, ActionKind kind, ActionStatus status,
                         String summary, String paramsJson, List<String> warnings, String bindingHash,
                         String resultJson) {

    public ActionView {
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
    }
}
