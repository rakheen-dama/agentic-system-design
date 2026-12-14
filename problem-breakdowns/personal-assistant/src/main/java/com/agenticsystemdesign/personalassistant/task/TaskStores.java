package com.agenticsystemdesign.personalassistant.task;

import com.agenticsystemdesign.personalassistant.cell.Cell;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Opens a cell's task store (it lives in the cell's database, so it can only be opened from the cell). */
@Component
public class TaskStores {

    private final JsonMapper json;

    TaskStores(JsonMapper json) {
        this.json = json;
    }

    public TaskStore of(Cell cell) {
        return new JdbcTaskStore(cell, json);
    }
}
