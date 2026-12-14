package com.agenticsystemdesign.personalassistant.conversation;

import com.agenticsystemdesign.personalassistant.cell.Cell;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Opens a cell's event log (the log lives in the cell's database, so it can only be opened from the cell). */
@Component
public class EventLogs {

    private final LiveStream live;
    private final JsonMapper json;

    EventLogs(LiveStream live, JsonMapper json) {
        this.live = live;
        this.json = json;
    }

    public EventLog of(Cell cell) {
        return new JdbcEventLog(cell, live, json);
    }
}
