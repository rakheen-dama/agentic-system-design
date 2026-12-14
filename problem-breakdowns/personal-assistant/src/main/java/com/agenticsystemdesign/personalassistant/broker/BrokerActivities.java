package com.agenticsystemdesign.personalassistant.broker;

import io.temporal.activity.ActivityInterface;
import io.temporal.activity.ActivityMethod;

/**
 * The executor, on the trusted task queue {@code broker} (WP-A). A task workflow calls it once its action is
 * APPROVED; the executor reads the credential from the vault, sends exactly the approved parameters, and settles the
 * action. Retried by Temporal after a crash: a retry that finds the action EXECUTING recovers it ({@code
 * RecoveryPlan}) instead of sending again blindly.
 */
@ActivityInterface
public interface BrokerActivities {

    String TASK_QUEUE = "broker";

    /** Executes an APPROVED action; returns it settled (DONE, FAILED or UNKNOWN), or as found if not APPROVED. */
    @ActivityMethod
    ActionView execute(String actionId);
}
