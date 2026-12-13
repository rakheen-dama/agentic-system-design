package com.agenticsystemdesign.evals.evalset;

import com.agenticsystemdesign.evals.Conflict;
import com.agenticsystemdesign.evals.seed.Hashes;
import com.agenticsystemdesign.evals.shop.PolicyLibrary;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.json.JsonMapper;

/**
 * The eval set in Postgres.
 *
 * <p>Guarantees:
 * <ul>
 *   <li>a case exists only with a reviewer, a fixture and an expected outcome (checked here, and by the table's
 *       {@code check}s); an admitted version is never changed (a trigger refuses UPDATE and DELETE): an edit is a
 *       new version;</li>
 *   <li>its fixture hash is computed at admission from the fixture and the policy versions in force on its date, so
 *       the case keeps the policy it was written for whatever the live shop says later;</li>
 *   <li>a case's split is an append-only history; once a case has been TUNING it never goes back to HELD_OUT
 *       (checked here, and by a trigger on {@code case_splits}).</li>
 * </ul>
 */
@Component
public class JdbcCaseStore implements CaseStore {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String COLUMNS = """
            c.case_id, c.version, c.body::text as body, c.fixture_hash, c.source, c.drafted_by, c.reviewed_by,
            c.reviewed_at, c.note,
            (select s.split from case_splits s where s.case_id = c.case_id order by s.id desc limit 1) as split""";

    private final JdbcClient jdbc;
    private final PolicyLibrary policies;
    private final TransactionOperations tx;

    public JdbcCaseStore(JdbcClient jdbc, PolicyLibrary policies, TransactionOperations tx) {
        this.jdbc = jdbc;
        this.policies = policies;
        this.tx = tx;
    }

    /** The latest version of every case that isn't retired, with its current split. */
    @Override
    public List<StoredCase> active() {
        return jdbc.sql("select " + COLUMNS + """
                         from cases c
                        where c.version = (select max(m.version) from cases m where m.case_id = c.case_id)
                          and c.case_id not in (select case_id from case_retirements)
                        order by c.case_id""")
                .query(JdbcCaseStore::row).list();
    }

    @Override
    public Optional<StoredCase> get(String caseId, int version) {
        return jdbc.sql("select " + COLUMNS + " from cases c where c.case_id = ? and c.version = ?")
                .params(caseId, version).query(JdbcCaseStore::row).optional();
    }

    /** The case's split now: the latest row of its history. Empty for a case that was never admitted. */
    public Optional<Split> currentSplit(String caseId) {
        return jdbc.sql("select split from case_splits where case_id = ? order by id desc limit 1")
                .param(caseId).query(String.class).optional().map(Split::valueOf);
    }

    @Override
    public StoredCase admit(EvalCase body, Provenance provenance, Split split) {
        if (provenance.reviewedBy() == null || provenance.reviewedBy().isBlank()) {
            throw new IllegalArgumentException("case " + body.caseId() + " has no reviewer: only reviewed cases run");
        }
        body.requireAdmissible();
        List<String> refs = policies.refsInForce(body.fixture().asOf());
        if (refs.isEmpty()) {
            throw new IllegalStateException("no policy is in force on " + body.fixture().asOf()
                    + ": seed the shop's policies before the eval set");
        }
        String hash = FixtureHash.of(body.fixture(), refs);
        Instant reviewedAt = provenance.reviewedAt() != null ? provenance.reviewedAt() : Instant.now();
        return tx.execute(status -> {
            int version = jdbc.sql("select coalesce(max(version), 0) + 1 from cases where case_id = ?")
                    .param(body.caseId()).query(Integer.class).single();
            jdbc.sql("""
                            insert into cases (case_id, version, category, body, fixture_hash, source, drafted_by,
                                               reviewed_by, reviewed_at, note)
                            values (?, ?, ?, cast(? as jsonb), ?, ?, ?, ?, ?, ?)""")
                    .params(body.caseId(), version, body.category().name(), JSON.writeValueAsString(body), hash,
                            provenance.source(), provenance.draftedBy(), provenance.reviewedBy(),
                            Timestamp.from(reviewedAt), provenance.note())
                    .update();
            Optional<Split> current = currentSplit(body.caseId());
            if (current.isEmpty() || current.get() != split) {
                if (current.isPresent() && current.get() == Split.TUNING) {
                    throw new Conflict("case " + body.caseId() + " has been TUNING: it can't be "
                            + "held out again (its details may have guided a change)");
                }
                jdbc.sql("insert into case_splits (case_id, split, reason) values (?, ?, ?)")
                        .params(body.caseId(), split.name(),
                                "admitted as v" + version + ", reviewed by " + provenance.reviewedBy())
                        .update();
            }
            return new StoredCase(body, version, hash, split, new Provenance(provenance.source(),
                    provenance.draftedBy(), provenance.reviewedBy(), reviewedAt, provenance.note()));
        });
    }

    /** {@code set@} and 10 hex of the SHA-256 of the sorted {@code caseId:version} list. */
    @Override
    public String setVersion(List<StoredCase> cases) {
        String ids = cases.stream().map(c -> c.caseId() + ":" + c.version()).sorted()
                .collect(Collectors.joining("\n"));
        return "set@" + Hashes.sha256(ids).substring(0, 10);
    }

    private static StoredCase row(ResultSet rs, int i) throws SQLException {
        EvalCase body = JSON.readValue(rs.getString("body"), EvalCase.class);
        Provenance provenance = new Provenance(rs.getString("source"), rs.getString("drafted_by"),
                rs.getString("reviewed_by"), rs.getTimestamp("reviewed_at").toInstant(), rs.getString("note"));
        return new StoredCase(body, rs.getInt("version"), rs.getString("fixture_hash"),
                Split.valueOf(rs.getString("split")), provenance);
    }
}
