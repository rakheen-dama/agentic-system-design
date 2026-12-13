package com.agenticsystemdesign.agentsandharnesses.tools;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Guarantee: a run's edits are recorded once each, at the seq the workflow chose ({@code WorkspaceRef.editCount}),
 * and read back in that order. A retried {@code edit_file} inserts the same key and changes nothing.
 */
@Component
class EditLog {

    private static final String SELECT = "select path, op, old_text, new_text, prior_hash from workspace_edits";

    private final JdbcClient jdbc;

    EditLog(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Records {@code edit} at {@code editSeq} unless that seq is taken. A seq holding a different edit is a harness
     * bug (two calls given the same seq), not something a retry fixes.
     */
    void record(String runId, int editSeq, Edit edit) {
        jdbc.sql("""
                insert into workspace_edits (run_id, edit_seq, path, op, old_text, new_text, prior_hash)
                values (:run, :seq, :path, :op, :old, :new, :prior)
                on conflict (run_id, edit_seq) do nothing""")
                .param("run", runId).param("seq", editSeq).param("path", edit.path()).param("op", edit.op().name())
                .param("old", edit.oldText()).param("new", edit.newText()).param("prior", edit.prior())
                .update();
        Edit recorded = jdbc.sql(SELECT + " where run_id = :run and edit_seq = :seq")
                .param("run", runId).param("seq", editSeq).query(EditLog::edit).single();
        if (!recorded.equals(edit)) {
            throw new IllegalStateException("edit_seq " + editSeq + " of run " + runId + " already holds another edit");
        }
    }

    /** The run's first {@code count} edits in order; fewer only if fewer were recorded. */
    List<Edit> first(String runId, int count) {
        return jdbc.sql(SELECT + " where run_id = :run and edit_seq < :count order by edit_seq")
                .param("run", runId).param("count", count).query(EditLog::edit).list();
    }

    private static Edit edit(ResultSet rs, int row) throws SQLException {
        return new Edit(rs.getString("path"), Edit.Op.valueOf(rs.getString("op")), rs.getString("old_text"),
                rs.getString("new_text"), rs.getString("prior_hash"));
    }
}
