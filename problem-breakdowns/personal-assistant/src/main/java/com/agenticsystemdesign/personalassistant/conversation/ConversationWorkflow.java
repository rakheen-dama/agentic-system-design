package com.agenticsystemdesign.personalassistant.conversation;

import io.temporal.workflow.UpdateMethod;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;

/**
 * One per user ({@code conv-<user>}), on the user's cell queue: the single place the user's messages are saved and
 * routed to a task (WP-B). Started by the first message (Update-with-start).
 */
@WorkflowInterface
public interface ConversationWorkflow {

    static String id(String userId) {
        return "conv-" + userId;
    }

    /** @param carried state from the previous run when it continued as new, or null */
    @WorkflowMethod
    void run(ConversationState carried);

    /** Saves the message and queues it for routing; returns its seq once saved. */
    @UpdateMethod
    long postMessage(String text);

    /**
     * What a conversation carries across continue-as-new.
     *
     * @param pendingQuestionSeq seq of an open clarifying question, or 0
     * @param candidateTaskIds   the tasks that question asked about
     */
    record ConversationState(long pendingQuestionSeq, java.util.List<String> candidateTaskIds) { }
}
