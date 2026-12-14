package com.agenticsystemdesign.personalassistant.task;

import com.agenticsystemdesign.personalassistant.AgentProperties;
import com.agenticsystemdesign.personalassistant.browser.Browser;
import com.agenticsystemdesign.personalassistant.cell.Cell;
import com.agenticsystemdesign.personalassistant.cell.CellComponent;
import com.agenticsystemdesign.personalassistant.conversation.EventLogs;
import com.agenticsystemdesign.personalassistant.conversation.LiveStream;
import com.agenticsystemdesign.personalassistant.gateway.BudgetLedger;
import com.agenticsystemdesign.personalassistant.gateway.ModelGateway;
import com.agenticsystemdesign.personalassistant.memory.Memories;
import com.agenticsystemdesign.personalassistant.memory.Memory;
import com.agenticsystemdesign.personalassistant.trace.TraceLog;
import com.agenticsystemdesign.personalassistant.world.WorldClock;
import io.temporal.client.WorkflowClient;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Plumbing: the task workflow, and its activities built from one cell (its database, broker session, memory). */
@Component
class TaskComponent implements CellComponent {

    private final TaskActivitiesImpl.Shared shared;
    private final TaskStores stores;
    private final EventLogs logs;
    private final ObjectProvider<Memories> memories;

    TaskComponent(AgentProperties props, ModelGateway gateway, BudgetLedger budgets, LiveStream live,
                  AgentVersions versions, TraceLog trace, WorkflowClient client, JsonMapper json, WorldClock clock,
                  TaskStores stores, EventLogs logs, ObjectProvider<Memories> memories) {
        this.shared = new TaskActivitiesImpl.Shared(props, gateway, budgets, live, versions, trace, client, json,
                clock::today);
        this.stores = stores;
        this.logs = logs;
        this.memories = memories;
    }

    @Override
    public List<Class<?>> workflowTypes() {
        return List.of(TaskWorkflowImpl.class);
    }

    @Override
    public List<Object> activitiesFor(Cell cell) {
        TaskStore store = stores.of(cell);
        Supplier<Memory> memory = () -> memories.getObject().of(cell); // WP-C's memory, opened on first use
        var props = shared.props();
        var browser = new Browser(cell, store, shared.json(), props.context().pageChars());
        var tools = new ToolRunner(cell, browser, memory, props.memory().searchK());
        return List.of(new TaskActivitiesImpl(cell, shared, store, logs.of(cell), memory, tools));
    }
}
