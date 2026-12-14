package com.agenticsystemdesign.personalassistant.broker;

import com.agenticsystemdesign.personalassistant.cell.CellRegistry;
import com.agenticsystemdesign.personalassistant.conversation.EventDraft;
import com.agenticsystemdesign.personalassistant.conversation.EventLogs;
import com.agenticsystemdesign.personalassistant.conversation.EventType;
import com.agenticsystemdesign.personalassistant.task.TaskWorkflow;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowNotFoundException;
import java.util.List;
import java.util.Map;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * The user's channel for decisions: the only way an action gets approved. The user is the verified token's
 * {@code sub}, never something the agent (or the request body) says. After the broker moves the action, the decision
 * goes into the user's conversation log and the task is signalled; the signal carries no authority (the task re-reads
 * the action from the broker), so a lost or duplicate signal changes nothing.
 * <ul>
 *   <li>{@code GET /approvals}: open cards (awaiting approval, or UNKNOWN);</li>
 *   <li>{@code GET /approvals/{id}};</li>
 *   <li>{@code POST /approvals/{id} {approve, bindingHash}}: 409 if the action moved on or changed; the same
 *       decision repeated is answered again (and logged once), so a client may retry;</li>
 *   <li>{@code POST /approvals/{id}/resolve {happened}}: settles an UNKNOWN action.</li>
 * </ul>
 */
@RestController
@RequestMapping("/approvals")
class ApprovalsController {

    record Decision(boolean approve, String bindingHash) { }

    record Resolution(boolean happened) { }

    private final Broker broker;
    private final CellRegistry cells;
    private final EventLogs eventLogs;
    private final WorkflowClient temporal;
    private final JsonMapper json;

    ApprovalsController(Broker broker, CellRegistry cells, EventLogs eventLogs, WorkflowClient temporal,
                        JsonMapper json) {
        this.broker = broker;
        this.cells = cells;
        this.eventLogs = eventLogs;
        this.temporal = temporal;
        this.json = json;
    }

    @GetMapping
    List<ActionView> open(@AuthenticationPrincipal Jwt jwt) {
        return broker.open(jwt.getSubject());
    }

    @GetMapping("/{actionId}")
    ActionView get(@AuthenticationPrincipal Jwt jwt, @PathVariable String actionId) {
        return broker.get(jwt.getSubject(), actionId);
    }

    @PostMapping("/{actionId}")
    ActionView decide(@AuthenticationPrincipal Jwt jwt, @PathVariable String actionId, @RequestBody Decision decision) {
        String userId = jwt.getSubject();
        ActionView action = broker.decide(userId, actionId, decision.approve(), decision.bindingHash());
        eventLogs.of(cells.cell(userId)).append(new EventDraft(EventType.APPROVAL_DECIDED, action.taskId(),
                "decided:" + actionId, json.valueToTree(Map.of("actionId", actionId, "approved", decision.approve()))));
        signalTask(action);
        return action;
    }

    @PostMapping("/{actionId}/resolve")
    ActionView resolve(@AuthenticationPrincipal Jwt jwt, @PathVariable String actionId,
                       @RequestBody Resolution resolution) {
        ActionView action = broker.resolveUnknown(jwt.getSubject(), actionId, resolution.happened());
        signalTask(action);
        return action;
    }

    private void signalTask(ActionView action) {
        try {
            temporal.newWorkflowStub(TaskWorkflow.class, TaskWorkflow.id(action.taskId()))
                    .actionDecided(action.actionId());
        } catch (WorkflowNotFoundException e) {
            // No run is waiting: the task reads the action from the broker when it next runs.
        }
    }
}
