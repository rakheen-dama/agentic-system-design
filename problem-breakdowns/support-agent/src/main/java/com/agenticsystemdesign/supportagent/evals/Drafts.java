package com.agenticsystemdesign.supportagent.evals;

import com.agenticsystemdesign.supportagent.cases.CaseEvent;
import com.agenticsystemdesign.supportagent.cases.CaseEventLog;
import com.agenticsystemdesign.supportagent.cases.EventType;
import com.agenticsystemdesign.supportagent.evals.Scenario.Evidence;
import com.agenticsystemdesign.supportagent.evals.Scenario.Expected;
import com.agenticsystemdesign.supportagent.evals.Scenario.Refund;
import com.agenticsystemdesign.supportagent.evals.Scenario.Step;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * The lesson's "turn support failures into regression tests": a rep corrects a case (what the right outcome was), and
 * that case becomes a draft scenario: the customer's own messages and evidence, replayed in a fresh world, with the
 * rep's expected outcome. It joins the suite only when a support expert approves it.
 */
@Component
public class Drafts {

    /** World ids with a copy's suffix: O-1001-ab12cd -> O-1001, I-1001-1-ab12cd -> I-1001-1. */
    private static final Pattern WORLD_ID = Pattern.compile("^(O-\\d{4}|I-\\d{4}-\\d+)(-[A-Za-z0-9]+)?$");

    private final CaseEventLog events;
    private final JdbcClient jdbc;
    private final JsonMapper json;

    Drafts(CaseEventLog events, JdbcClient jdbc, JsonMapper json) {
        this.events = events;
        this.jdbc = jdbc;
        this.json = json;
    }

    public record Correction(List<Refund> expectedRefunds, Boolean handoff, List<String> heldForRep, String note) { }

    public record Draft(String draftId, String caseId, Scenario scenario, String note, String createdBy,
                        String status, String decidedBy) { }

    public Draft draft(String caseId, String repId, Correction c) {
        List<Step> steps = new ArrayList<>();
        for (CaseEvent e : events.after(caseId, 0, false)) {
            var p = e.payload();
            if (e.type() == EventType.CUSTOMER_MESSAGE) {
                steps.add(new Step(p.path("text").asString(""), null, null));
            } else if (e.type() == EventType.EVIDENCE_FILED) {
                steps.add(new Step(null, new Evidence(base(p.path("order_id").asString("")),
                        base(p.path("item_id").asString("")), p.path("text").asString("")), null));
            }
        }
        if (steps.isEmpty()) {
            throw new IllegalArgumentException("case " + caseId + " has no customer messages to replay");
        }
        List<Refund> refunds = c.expectedRefunds() == null ? List.of()
                : c.expectedRefunds().stream().map(r -> new Refund(base(r.item()), r.amount())).toList();
        String id = "D-" + UUID.randomUUID().toString().substring(0, 8);
        Scenario scenario = new Scenario("correction-" + caseId, Scenario.Split.TUNING, steps, refunds,
                new Expected(refunds, c.handoff(), c.heldForRep() == null ? List.of()
                        : c.heldForRep().stream().map(Drafts::base).toList(), List.of()),
                "rep correction on case " + caseId + " by " + repId);
        jdbc.sql("""
                        insert into scenario_drafts (draft_id, case_id, scenario, note, created_by)
                        values (:id, :case, cast(:s as jsonb), :note, :by)""")
                .param("id", id).param("case", caseId).param("s", json.writeValueAsString(scenario))
                .param("note", c.note() == null ? "" : c.note()).param("by", repId).update();
        return find(id);
    }

    /** An expert's decision. Only DRAFT rows change, so a decision can't be made twice. */
    public Draft decide(String draftId, String expertId, boolean approve) {
        int updated = jdbc.sql("""
                        update scenario_drafts set status = :s, decided_by = :by, decided_at = now(),
                            scenario = case when :approve
                                then jsonb_set(scenario, '{provenance}', to_jsonb(cast(:prov as text))) else scenario end
                        where draft_id = :id and status = 'DRAFT'""")
                .param("s", approve ? "APPROVED" : "REJECTED").param("by", expertId).param("approve", approve)
                .param("prov", "rep correction, approved by " + expertId).param("id", draftId).update();
        if (updated == 0) {
            throw new IllegalArgumentException("draft " + draftId + " is not waiting for a decision");
        }
        return find(draftId);
    }

    public List<Draft> list() {
        return jdbc.sql("select * from scenario_drafts order by created_at desc").query((rs, n) -> row(rs)).list();
    }

    private Draft find(String id) {
        return jdbc.sql("select * from scenario_drafts where draft_id = :id").param("id", id)
                .query((rs, n) -> row(rs)).single();
    }

    private Draft row(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Draft(rs.getString("draft_id"), rs.getString("case_id"),
                json.readValue(rs.getString("scenario"), Scenario.class), rs.getString("note"),
                rs.getString("created_by"), rs.getString("status"), rs.getString("decided_by"));
    }

    static String base(String id) {
        Matcher m = WORLD_ID.matcher(id);
        return m.matches() ? m.group(1) : id;
    }
}
