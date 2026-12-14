package com.agenticsystemdesign.personalassistant.conversation;

import com.agenticsystemdesign.personalassistant.conversation.ConversationActivities.Route;
import com.agenticsystemdesign.personalassistant.conversation.ConversationActivities.RouteRequest;
import com.agenticsystemdesign.personalassistant.task.TaskMessage;
import io.temporal.activity.ActivityOptions;
import io.temporal.failure.ActivityFailure;
import io.temporal.common.RetryOptions;
import io.temporal.workflow.Workflow;
import io.temporal.workflow.WorkflowInit;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Component 3: one user's conversation ({@code conv-<user>}), the single place their messages are routed.
 *
 * <p>Guarantees, and what makes them hold:
 * <ul>
 *   <li><b>A message is saved before the user hears back</b>: {@code postMessage} (an Update) returns only once the
 *       USER_MESSAGE is committed; routing and the reply come after.</li>
 *   <li><b>Messages are routed one at a time, in the order their saves completed</b>: the handler only queues; the main loop routes, so two
 *       messages can't race each other into tasks.</li>
 *   <li><b>A message reaches exactly the task it is routed to</b> ({@link RouteChoice} validates the choice). An
 *       ambiguous one waits for the user's answer to a clarifying question; then the message and the answer are
 *       delivered to the chosen task together.</li>
 * </ul>
 * After {@link #CONTINUE_AS_NEW_AFTER} messages it continues as new, carrying the queue and any open question.
 */
public class ConversationWorkflowImpl implements ConversationWorkflow {

    static final int CONTINUE_AS_NEW_AFTER = 100;

    private final ConversationActivities activities = Workflow.newActivityStub(ConversationActivities.class,
            ActivityOptions.newBuilder()
                    .setStartToCloseTimeout(Duration.ofMinutes(5)) // the router's call goes through the gateway
                    .setRetryOptions(RetryOptions.newBuilder().setInitialInterval(Duration.ofSeconds(1))
                            .setBackoffCoefficient(2).setMaximumInterval(Duration.ofSeconds(20))
                            .setMaximumAttempts(8).build()) // a message that can't be routed mustn't block the rest
                    .build());

    private final List<TaskMessage> queue = new ArrayList<>();
    private final List<TaskMessage> clarifying = new ArrayList<>();
    private List<String> candidateTaskIds = List.of();
    private int routed;

    /** Runs before any handler (also the Update that came with the start), so a continued run's queue is there. */
    @WorkflowInit
    public ConversationWorkflowImpl(ConversationState carried) {
        if (carried != null) {
            queue.addAll(carried.queue());
            clarifying.addAll(carried.clarifying());
            candidateTaskIds = carried.candidateTaskIds();
        }
    }

    @Override
    public long postMessage(String text) {
        String updateId = Workflow.getCurrentUpdateInfo().orElseThrow().getUpdateId();
        long seq = activities.saveMessage(updateId, text);
        if (queue.stream().noneMatch(m -> m.seq() == seq)) {
            queue.add(new TaskMessage(seq, text));
            queue.sort(Comparator.comparingLong(TaskMessage::seq));
        }
        return seq;
    }

    @Override
    public void run(ConversationState carried) {
        while (true) {
            Workflow.await(() -> !queue.isEmpty() || routed >= CONTINUE_AS_NEW_AFTER);
            if (!queue.isEmpty()) {
                route(queue.removeFirst());
                routed++;
                continue;
            }
            Workflow.await(Workflow::isEveryHandlerFinished);
            if (queue.isEmpty()) {
                Workflow.continueAsNew(new ConversationState(List.copyOf(queue), List.copyOf(clarifying),
                        candidateTaskIds));
            }
        }
    }

    private void route(TaskMessage message) {
        Route route;
        try {
            route = activities.route(new RouteRequest(message, List.copyOf(clarifying), candidateTaskIds));
        } catch (ActivityFailure failure) {
            // It stays saved in the conversation; the user is asked to send it again, and the next message is routed.
            try {
                activities.couldNotRoute(message);
            } catch (ActivityFailure again) {
                // nothing more to do here: the message is in the log for the user to see
            }
            return;
        }
        switch (route.kind()) {
            case "TASK" -> deliver(route.taskId(), message);
            case "NEW" -> deliver(activities.createTask(message.seq(), route.goal()), message);
            default -> { // CLARIFY: the question is out; this message waits for the answer with the earlier ones
                clarifying.add(message);
                candidateTaskIds = route.candidateTaskIds();
            }
        }
    }

    /** The message, after any it answers a question about, to its task. */
    private void deliver(String taskId, TaskMessage message) {
        List<TaskMessage> messages = new ArrayList<>(clarifying);
        messages.add(message);
        clarifying.clear();
        candidateTaskIds = List.of();
        activities.deliver(taskId, messages);
    }
}
