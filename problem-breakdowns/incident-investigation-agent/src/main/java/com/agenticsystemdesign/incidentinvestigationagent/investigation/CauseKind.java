package com.agenticsystemdesign.incidentinvestigationagent.investigation;

/** What kind of cause a proposal names: structured, so code can grade it against a case's expected cause. */
public enum CauseKind {
    DEPLOY, CONFIG_CHANGE, FLAG_CHANGE, JOB, DEPENDENCY_FAILURE, RESOURCE_EXHAUSTION, EXTERNAL
}
