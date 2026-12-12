package com.agenticsystemdesign.agentsandharnesses.run;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.contracts.AdmissionActivities;
import io.temporal.failure.ApplicationFailure;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * At most {@code agent.admission.slots-per-requester} open runs per requester, held by the database rather than by
 * a check: a slot is a row keyed by (requester, slot index), with the index below the cap, and a run can hold one
 * row at most ({@code run_id} is unique). Two runs racing for the last slot both insert; the key lets one in.
 * A run that finds every slot taken fails its attempt, and Temporal retries it with backoff: the wait is visible as
 * the attempt count in the run's history.
 */
@Component
public class AdmissionActivitiesImpl implements AdmissionActivities {

    /** The {@code ApplicationFailure} type of a full house: retryable, so the run waits. */
    static final String NO_FREE_SLOT = "NoFreeSlot";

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
    public void acquireSlot(String requester, String runId) {
        for (int slot = 0; slot < slotsPerRequester; slot++) {
            jdbc.sql("insert into run_slots (requester, slot, run_id) values (?, ?, ?) on conflict do nothing")
                    .params(requester, slot, runId)
                    .update();
            if (holds(runId)) {
                return; // this insert, or an earlier attempt of the same run: idempotent per run
            }
        }
        throw ApplicationFailure.newFailure("all " + slotsPerRequester + " slots of " + requester
                + " are taken; waiting", NO_FREE_SLOT);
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
