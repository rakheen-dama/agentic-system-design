package com.agenticsystemdesign.evals.run;

/** One trial: run x version x case x trial number. The trials table's primary key. */
public record TrialKey(String runId, String versionId, String caseId, int trial) {

    /** The gateway run that pays for this trial's model calls. */
    public String gatewayRunId() {
        return runId + "/" + versionId + "/" + caseId + "/" + trial;
    }
}
