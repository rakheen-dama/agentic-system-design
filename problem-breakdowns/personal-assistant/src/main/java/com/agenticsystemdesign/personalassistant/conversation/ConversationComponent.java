package com.agenticsystemdesign.personalassistant.conversation;

import com.agenticsystemdesign.personalassistant.AgentProperties;
import com.agenticsystemdesign.personalassistant.cell.Cell;
import com.agenticsystemdesign.personalassistant.cell.CellComponent;
import com.agenticsystemdesign.personalassistant.gateway.BudgetLedger;
import com.agenticsystemdesign.personalassistant.gateway.ModelGateway;
import com.agenticsystemdesign.personalassistant.task.TaskStores;
import com.agenticsystemdesign.personalassistant.world.WorldClock;
import io.temporal.client.WorkflowClient;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Plumbing: the conversation workflow, and its activities built from one cell. */
@Component
class ConversationComponent implements CellComponent {

    private final ConversationActivitiesImpl.Shared shared;
    private final EventLogs logs;
    private final TaskStores tasks;

    ConversationComponent(AgentProperties props, ModelGateway gateway, BudgetLedger budgets, WorkflowClient client,
                          JsonMapper json, WorldClock clock, EventLogs logs, TaskStores tasks) {
        this.shared = new ConversationActivitiesImpl.Shared(props, gateway, budgets, client, json, clock::today);
        this.logs = logs;
        this.tasks = tasks;
    }

    @Override
    public List<Class<?>> workflowTypes() {
        return List.of(ConversationWorkflowImpl.class);
    }

    @Override
    public List<Object> activitiesFor(Cell cell) {
        return List.of(new ConversationActivitiesImpl(cell, shared, logs.of(cell), tasks.of(cell)));
    }
}
