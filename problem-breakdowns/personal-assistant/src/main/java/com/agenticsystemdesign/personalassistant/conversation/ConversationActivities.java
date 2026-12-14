package com.agenticsystemdesign.personalassistant.conversation;

import com.agenticsystemdesign.personalassistant.task.TaskMessage;
import io.temporal.activity.ActivityInterface;
import java.util.List;

/**
 * Everything the conversation workflow does outside itself, built per cell. Each is safe to retry: the message is
 * saved under its update's id, a task's id is its first message's seq, delivery is a signal-with-start the task
 * dedupes by seq, and the CLARIFY event is keyed by the message it answers.
 */
@ActivityInterface(namePrefix = "Conversation")
public interface ConversationActivities {

    /**
     * @param message           the message to route
     * @param earlier           the messages an open question is about (empty if none)
     * @param candidateTaskIds  that question's candidates, or empty: then every open or recent task is offered
     */
    record RouteRequest(TaskMessage message, List<TaskMessage> earlier, List<String> candidateTaskIds) { }

    /** @param kind TASK | NEW | CLARIFY; {@code candidateTaskIds} set for CLARIFY (the question is already sent) */
    record Route(String kind, String taskId, String goal, List<String> candidateTaskIds) { }

    /** Saves a USER_MESSAGE (once per update id); returns its seq. */
    long saveMessage(String updateId, String text);

    Route route(RouteRequest request);

    /** Creates the task a message starts; its id comes from the message's seq. */
    String createTask(long seq, String goal);

    /** Signal-with-start of {@code task-<taskId>}, one {@code userMessage} per message, in order. */
    void deliver(String taskId, List<TaskMessage> messages);

    /** Routing failed past its retries: the harness tells the user to send the message again. */
    void couldNotRoute(TaskMessage message);
}
