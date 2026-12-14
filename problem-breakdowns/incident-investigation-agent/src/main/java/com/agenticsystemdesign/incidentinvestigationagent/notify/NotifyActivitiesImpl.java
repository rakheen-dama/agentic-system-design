package com.agenticsystemdesign.incidentinvestigationagent.notify;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Placeholder (WP0): no updates, no Slack; the final report is saved (a report row and a FINAL update row). WP-C
 * replaces it with the summarizer, the update policy and posting once.
 */
@Component
public class NotifyActivitiesImpl implements NotifyActivities {

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;

    NotifyActivitiesImpl(JdbcClient jdbc, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.tx = tx;
    }

    @Override
    public UpdateResult initialAssessment(String investigationId) {
        return new UpdateResult(false, 0, null);
    }

    @Override
    public UpdateResult maybeUpdate(String investigationId, int lastVersion) {
        return new UpdateResult(false, lastVersion, null);
    }

    @Override
    public UpdateResult heartbeat(String investigationId) {
        return new UpdateResult(false, 0, null);
    }

    @Override
    public void finalReport(String investigationId, ReportInput report) {
        tx.executeWithoutResult(status -> {
            int saved = jdbc.sql("""
                            insert into reports (investigation_id, label, proposal_seq, verdict, text)
                            values (:i, :label, :p, :v, :text) on conflict (investigation_id) do nothing""")
                    .param("i", investigationId).param("label", report.label().name())
                    .param("p", report.proposalSeq()).param("v", report.verdict()).param("text", report.text())
                    .update();
            if (saved == 1) {
                jdbc.sql("""
                                insert into updates (investigation_id, seq, kind, text)
                                select :i, coalesce(max(seq), 0) + 1, 'FINAL', :text
                                from updates where investigation_id = :i""")
                        .param("i", investigationId).param("text", report.text()).update();
            }
        });
    }
}
