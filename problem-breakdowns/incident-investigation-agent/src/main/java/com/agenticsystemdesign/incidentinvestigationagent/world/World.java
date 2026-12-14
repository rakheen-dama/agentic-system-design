package com.agenticsystemdesign.incidentinvestigationagent.world;

import java.time.Instant;
import java.util.List;

/**
 * The fake production Marlow Market runs in: what its metrics, error tracker, logs, deploy and config history and
 * repositories hold, per realm. The agent never writes here; people (the demo, the evals) do.
 *
 * <p>Guarantees: an incident materialises deterministically (the same values relative to its alert in every realm);
 * a snapshot holds only rows at or before its cutoff (no fix commit, no postmortem); changing production needs an
 * OPERATE credential, which the investigation worker never holds.
 */
public interface World {

    /** Materialises a scenario's signals, changes and commits around an alert at {@code alertAt} in {@code realm}. */
    StartedIncident startIncident(String scenario, Instant alertAt, String realm);

    /** Adds the scenario's post-incident artifacts (fix commit, revert, postmortem) to its latest incident there. */
    void resolveIncident(String realm, String scenario);

    /**
     * Rolls a change back, as an operator would.
     *
     * @throws CredentialRefusedException unless {@code token} is an OPERATE credential
     */
    void operatorRollback(String token, String realm, String changeId);

    /** Takes a source system down (it answers UNAVAILABLE) or brings it back, in one realm. */
    void setFault(String realm, SourceKind source, boolean down);

    /** Copies {@code fromRealm}'s rows with {@code ts <= cutoff} into {@code toRealm} (replacing what it held). */
    void snapshot(String fromRealm, String toRealm, Instant cutoff);

    /** Deletes every row of a realm (a replay's staging copy, once its snapshot is cut). Never the live realm. */
    void dropRealm(String realm);

    List<String> scenarios();

    /** The live world alerts arrive in: the newest live realm with an incident ({@code live} if none). */
    String currentLiveRealm();

    Scenario scenario(String id);
}
