package com.agenticsystemdesign.incidentinvestigationagent.investigation;

import com.agenticsystemdesign.incidentinvestigationagent.investigation.Payloads.Outcome;
import io.temporal.workflow.QueryMethod;
import io.temporal.workflow.SignalMethod;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;

/**
 * One investigation on queue {@code investigations}; workflow id = investigation id. Guarantee: Temporal owns the
 * run, so a finished activity never repeats after a worker restart, and the time limits are durable timers.
 */
@WorkflowInterface
public interface InvestigationWorkflow {

    String TASK_QUEUE = "investigations";

    @WorkflowMethod
    Outcome run(String investigationId);

    /** A related alert joined this investigation (intake's correlation). */
    @SignalMethod
    void alertAttached(String alertId);

    @QueryMethod
    Status status();

    /** What the investigation is doing, for the demo and the tests. */
    record Status(String phase, int step, int round, int alerts) { }
}
