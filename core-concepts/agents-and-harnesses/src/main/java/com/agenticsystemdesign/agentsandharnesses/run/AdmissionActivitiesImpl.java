package com.agenticsystemdesign.agentsandharnesses.run;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.contracts.AdmissionActivities;
import com.agenticsystemdesign.agentsandharnesses.contracts.FailureTypes;
import io.temporal.failure.ApplicationFailure;
import java.sql.Timestamp;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * At most {@code agent.admission.slots-per-requester} working runs per requester, held by the database rather than by
 * a check: a slot is a row keyed by (requester, slot index), with the index below the cap, and a run can hold one
 * row at most ({@code run_id} is unique). Two runs racing for the last slot both insert; the key lets one in.
 * A run that finds every slot taken fails its attempt, and Temporal retries it with backoff: the wait is visible as
 * the attempt count in the run's history.
 *
 * <p>A row is bounded, not reaped: it carries the run's execution deadline, and a row past it counts as free. A run
 * that dies without releasing (terminated, reset, timed out) can't hold its slot beyond the moment Temporal has
 * closed it for certain.
 */
@Component
public class AdmissionActivitiesImpl implements AdmissionActivities {

    private final JdbcClient jdbc;
    private final int slotsPerRequester;

    @Autowired
    public AdmissionActivitiesImpl(JdbcClient jdbc, AgentProperties properties) {
        this(jdbc, properties.admission().slotsPerRequester());
    }

    AdmissionActivitiesImpl(JdbcClient jdbc, int slotsPerRequester) {
        this.jdbc = jdbc;
        this.slotsPerRequester = slotsPerRequester;
    }

    @Override
    public void acquireSlot(String requester, String runId, long expiresAtMillis) {
        if (holds(runId)) {
            return; // an earlier attempt of the same run took it: idempotent per run
        }
        Timestamp expiresAt = Timestamp.from(Instant.ofEpochMilli(expiresAtMillis));
        for (int slot = 0; slot < slotsPerRequester; slot++) {
            jdbc.sql("""
                    insert into run_slots (requester, slot, run_id, expires_at) values (?, ?, ?, ?)
                    on conflict (requester, slot) do update
                        set run_id = excluded.run_id, acquired_at = now(), expires_at = excluded.expires_at
                        where run_slots.expires_at < now()""")
                    .params(requester, slot, runId, expiresAt)
                    .update();
            if (holds(runId)) {
                return; // a free slot, or one whose holder's deadline has passed
            }
        }
        throw ApplicationFailure.newFailure("all " + slotsPerRequester + " slots of " + requester
                + " are taken; waiting", FailureTypes.NO_FREE_SLOT);
    }

    @Override
    public void releaseSlot(String requester, String runId) {
        jdbc.sql("delete from run_slots where run_id = ?").params(runId).update();
    }

    private boolean holds(String runId) {
        return jdbc.sql("select count(*) from run_slots where run_id = ?").params(runId)
                .query(Integer.class).single() > 0;
    }
}
