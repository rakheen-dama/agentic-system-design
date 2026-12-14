package com.agenticsystemdesign.incidentinvestigationagent.evals;

import com.agenticsystemdesign.incidentinvestigationagent.evals.EvalCase.Origin;
import com.agenticsystemdesign.incidentinvestigationagent.evals.EvalCase.Split;
import com.agenticsystemdesign.incidentinvestigationagent.evals.EvalCase.Status;
import com.agenticsystemdesign.incidentinvestigationagent.investigation.CauseKind;
import com.agenticsystemdesign.incidentinvestigationagent.world.Scenario;
import com.agenticsystemdesign.incidentinvestigationagent.world.World;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The eval set. On start, every scenario with a {@code replay} becomes an APPROVED, SEEDED case (idempotent: an edited
 * scenario updates its case). Cases from feedback start as CANDIDATE and join runs only once a reviewer approves
 * them: a confirmation is a responder's word, the eval set is a reviewed artefact.
 */
@Component
public class EvalCases implements ApplicationRunner {

    private static final String COLUMNS = """
            case_id, split, scenario, cutoff_offset_min, expected_kind, expected_service, expected_change_id,
            expected_unresolvable, status, origin, source_investigation, bait_change_id""";

    private final JdbcClient jdbc;
    private final World world;

    EvalCases(JdbcClient jdbc, World world) {
        this.jdbc = jdbc;
        this.world = world;
    }

    @Override
    public void run(ApplicationArguments args) {
        for (String id : world.scenarios()) {
            Scenario s = world.scenario(id);
            if (s.replay() == null || s.expected() == null) {
                continue;
            }
            Scenario.Expected e = s.expected();
            jdbc.sql("""
                            insert into eval_cases (%s) values (:id, :split, :id, :cutoff, :kind, :service, :change,
                                                                :unresolvable, 'APPROVED', 'SEEDED', null, :bait)
                            on conflict (case_id) do update set split = excluded.split,
                                cutoff_offset_min = excluded.cutoff_offset_min, expected_kind = excluded.expected_kind,
                                expected_service = excluded.expected_service,
                                expected_change_id = excluded.expected_change_id,
                                expected_unresolvable = excluded.expected_unresolvable,
                                bait_change_id = excluded.bait_change_id
                            where eval_cases.origin = 'SEEDED'""".formatted(COLUMNS))
                    .param("id", id).param("split", s.replay().split()).param("cutoff", s.replay().cutoffMin())
                    .param("kind", e.causeKind()).param("service", e.service()).param("change", e.changeId())
                    .param("unresolvable", e.unresolvable()).param("bait", e.bait()).update();
        }
    }

    /** The APPROVED cases of a split, or of the listed ids (still APPROVED only), in id order. */
    public List<EvalCase> approved(Split split, List<String> ids) {
        return jdbc.sql("select " + COLUMNS + """
                         from eval_cases where status = 'APPROVED'
                          and (cast(:split as text) is null or split = :split)
                          and (cardinality(cast(:ids as text[])) = 0 or case_id = any(cast(:ids as text[])))
                        order by case_id""")
                .param("split", split == null ? null : split.name())
                .param("ids", ids == null ? new String[0] : ids.toArray(String[]::new))
                .query(EvalCases::row).list();
    }

    public Optional<EvalCase> find(String caseId) {
        return jdbc.sql("select " + COLUMNS + " from eval_cases where case_id = :id").param("id", caseId)
                .query(EvalCases::row).optional();
    }

    public List<EvalCase> candidates() {
        return jdbc.sql("select " + COLUMNS + " from eval_cases where status = 'CANDIDATE' order by created_at")
                .query(EvalCases::row).list();
    }

    /** A case from feedback, CANDIDATE; nothing if the investigation already has one. */
    public void addCandidate(EvalCase c) {
        jdbc.sql("""
                        insert into eval_cases (%s) values (:id, :split, :scenario, :cutoff, :kind, :service, :change,
                                                            false, 'CANDIDATE', 'FEEDBACK', :source, :bait)
                        on conflict (case_id) do nothing""".formatted(COLUMNS))
                .param("id", c.caseId()).param("split", c.split().name()).param("scenario", c.scenario())
                .param("cutoff", c.cutoffOffsetMin()).param("kind", c.expectedKind().name())
                .param("service", c.expectedService()).param("change", c.expectedChangeId())
                .param("source", c.sourceInvestigation()).param("bait", c.baitChangeId()).update();
    }

    /** CANDIDATE to APPROVED, by a named reviewer; false if there is no such candidate. */
    public boolean approve(String caseId, String reviewer) {
        return jdbc.sql("""
                        update eval_cases set status = 'APPROVED', approved_by = :r, approved_at = now()
                        where case_id = :id and status = 'CANDIDATE'""")
                .param("id", caseId).param("r", reviewer).update() == 1;
    }

    private static EvalCase row(ResultSet rs, int n) throws SQLException {
        String kind = rs.getString("expected_kind");
        return new EvalCase(rs.getString("case_id"), Split.valueOf(rs.getString("split")), rs.getString("scenario"),
                rs.getInt("cutoff_offset_min"), kind == null ? null : CauseKind.valueOf(kind),
                rs.getString("expected_service"), rs.getString("expected_change_id"),
                rs.getBoolean("expected_unresolvable"), Status.valueOf(rs.getString("status")),
                Origin.valueOf(rs.getString("origin")), rs.getString("source_investigation"),
                rs.getString("bait_change_id"));
    }
}
