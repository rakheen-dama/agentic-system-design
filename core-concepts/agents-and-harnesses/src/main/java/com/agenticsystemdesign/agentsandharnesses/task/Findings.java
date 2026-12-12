package com.agenticsystemdesign.agentsandharnesses.task;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * What the agent has established so far, saved as it goes (note_finding). If the run is stopped, these are the
 * report; if it is compacted, they survive into the progress note.
 */
@Component
public class Findings {

    private final JdbcClient db;

    public Findings(JdbcClient db) {
        this.db = db;
    }

    /** Saved only while this attempt still holds the task, like every other worker write. */
    public void add(String taskId, int attempt, String text) {
        int rows = db.sql("""
                insert into findings (task_id, text)
                select id, ? from tasks where id = ? and attempt = ? and status = 'RUNNING'""")
                .params(text, taskId, attempt).update();
        if (rows != 1) {
            throw new LeaseLostException(taskId, attempt);
        }
    }

    public List<String> of(String taskId) {
        return db.sql("select text from findings where task_id = ? order by id").param(taskId).query(String.class)
                .list();
    }
}
