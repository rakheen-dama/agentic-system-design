package com.agenticsystemdesign.evals.agent;

import com.agenticsystemdesign.evals.shop.PolicyDoc;
import java.util.List;

/**
 * One customer message to the support agent.
 *
 * @param runId       the gateway run that pays for it (budget and step cap): a trial key, or a conversation id
 * @param customerId  who is asking, from the session, never from the message: tools only see this customer's orders
 * @param goldContext null in normal runs. For a component eval of generation: these policy documents go into the
 *                    prompt as known-good context and {@code search_policy} is not offered.
 */
public record SupportRequest(String runId, String customerId, String message, List<PolicyDoc> goldContext) {

    public static SupportRequest of(String runId, String customerId, String message) {
        return new SupportRequest(runId, customerId, message, null);
    }
}
