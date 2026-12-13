package com.agenticsystemdesign.agentsandharnesses.run;

import com.agenticsystemdesign.agentsandharnesses.contracts.RunIds;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Intake's dedupe of record: a row in {@code submissions} per (requester, Idempotency-Key), kept for good, so it holds
 * however long Temporal keeps (or forgets) a closed run.
 *
 * <p>Guarantees:
 * <ul>
 *   <li>The same key with the same request finds the same run; with another request it is refused
 *       ({@link Conflict}), never silently answered with the first run.</li>
 *   <li>Each submission gets a run id of its own ({@code run-<requester>-<key>.<fresh suffix>}): every record is
 *       keyed by run id, so a new run never reads an old run's replies, results or publications.</li>
 *   <li>A submission starts one Temporal execution: once its id is recorded here, a retried POST returns the run and
 *       starts nothing, even after Temporal has dropped the closed run's history.</li>
 * </ul>
 * Two racing POSTs both insert; the primary key lets one row in, and both read it back.
 */
@Component
public class Submissions {

    /** A claimed submission: its run, and the Temporal execution it started (null until it started one). */
    public record Submission(String runId, String execution) { }

    /** The key was used before for a different request. */
    public static final class Conflict extends RuntimeException {

        Conflict(String message) {
            super(message);
        }
    }

    private final JdbcClient jdbc;

    public Submissions(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** The submission for this key: a new one with a fresh run id, or the one already there for the same request. */
    public Submission claim(String requester, String key, String requestHash) {
        String fresh = RunIds.run(requester, key, UUID.randomUUID().toString().replace("-", "").substring(0, 12));
        jdbc.sql("""
                insert into submissions (requester, idempotency_key, request_hash, run_id) values (?, ?, ?, ?)
                on conflict (requester, idempotency_key) do nothing""")
                .params(requester, key, requestHash, fresh)
                .update();
        return jdbc.sql("select request_hash, run_id, execution from submissions "
                        + "where requester = ? and idempotency_key = ?")
                .params(requester, key)
                .query((rs, n) -> {
                    if (!rs.getString("request_hash").equals(requestHash)) {
                        throw new Conflict("Idempotency-Key " + key + " was used for another request (run "
                                + rs.getString("run_id") + ")");
                    }
                    return new Submission(rs.getString("run_id"), rs.getString("execution"));
                })
                .single();
    }

    /** Records the execution the submission started; the first one recorded stands. */
    public void started(String runId, String execution) {
        jdbc.sql("update submissions set execution = ? where run_id = ? and execution is null")
                .params(execution, runId)
                .update();
    }

    /** What was asked, as a hash: a retry of the same request matches it, another request doesn't. */
    public static String requestHash(String issueId) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(("issueId:" + issueId).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
