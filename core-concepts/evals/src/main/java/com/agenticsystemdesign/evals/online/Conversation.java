package com.agenticsystemdesign.evals.online;

import com.agenticsystemdesign.evals.agent.AgentResult;
import com.agenticsystemdesign.evals.agent.TraceEvent;
import java.util.List;

/**
 * One stored production conversation: who asked what, which version answered (and in which arm of which
 * experiment), what it did, and the world it saw.
 *
 * @param experimentId null outside an experiment (then {@code arm} is null too)
 * @param orderId      the first order the agent touched: what the conversation was about, for reopens
 */
public record Conversation(String conversationId, String customerId, String experimentId, String arm,
                           String versionId, String message, String reply, AgentResult.Outcome outcome,
                           String orderId, List<TraceEvent> trace, WorldSnapshot snapshot) {

    public Conversation {
        trace = List.copyOf(trace);
    }
}
