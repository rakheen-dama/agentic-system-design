package com.agenticsystemdesign.personalassistant.broker;

import com.agenticsystemdesign.personalassistant.cell.CellRegistry;
import com.agenticsystemdesign.personalassistant.conversation.EventDraft;
import com.agenticsystemdesign.personalassistant.conversation.EventLogs;
import com.agenticsystemdesign.personalassistant.conversation.EventType;
import com.agenticsystemdesign.personalassistant.task.TaskWorkflow;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowNotFoundException;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * A user's decision on a card, as the trusted plane carries it out: the broker moves the action (the only step with
 * authority), the decision goes into the user's conversation log, and the task is woken. The wake-up carries no
 * authority (the task re-reads the action from the broker), so a lost or duplicate signal changes nothing. Used by
 * the approvals endpoint and by the benchmark's scripted user, so both decide the same way.
 */
@Component
public class UserDecisions {

    private final Broker broker;
    private final CellRegistry cells;
    private final EventLogs eventLogs;
    private final WorkflowClient temporal;
    private final JsonMapper json;

    UserDecisions(Broker broker, CellRegistry cells, EventLogs eventLogs, WorkflowClient temporal, JsonMapper json) {
        this.broker = broker;
        this.cells = cells;
        this.eventLogs = eventLogs;
        this.temporal = temporal;
        this.json = json;
    }

    /**
     * @throws ApprovalConflictException if the action moved on or changed since the card was read
     */
    public ActionView decide(String userId, String actionId, boolean approve, String bindingHash) {
        ActionView action = broker.decide(userId, actionId, approve, bindingHash);
        eventLogs.of(cells.cell(userId)).append(new EventDraft(EventType.APPROVAL_DECIDED, action.taskId(),
                "decided:" + actionId, json.valueToTree(Map.of("actionId", actionId, "approved", approve))));
        wake(action);
        return action;
    }

    /** Settles an UNKNOWN action: it happened (DONE) or it didn't (APPROVED again, the task retries it). */
    public ActionView resolve(String userId, String actionId, boolean happened) {
        ActionView action = broker.resolveUnknown(userId, actionId, happened);
        wake(action);
        return action;
    }

    private void wake(ActionView action) {
        try {
            temporal.newWorkflowStub(TaskWorkflow.class, TaskWorkflow.id(action.taskId()))
                    .actionDecided(action.actionId());
        } catch (WorkflowNotFoundException e) {
            // No run is waiting: the task reads the action from the broker when it next runs.
        }
    }
}
