package com.agenticsystemdesign.personalassistant.conversation;

import com.agenticsystemdesign.personalassistant.task.TaskMessage;
import io.temporal.workflow.UpdateMethod;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;
import java.util.List;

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
     * @param queue            saved messages not routed yet, in seq order
     * @param clarifying       the messages an open clarifying question is about (empty: no question open)
     * @param candidateTaskIds the tasks that question asked about
     */
    record ConversationState(List<TaskMessage> queue, List<TaskMessage> clarifying, List<String> candidateTaskIds) { }
}
