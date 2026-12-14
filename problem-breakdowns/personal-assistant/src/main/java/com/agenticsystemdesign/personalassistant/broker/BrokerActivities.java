package com.agenticsystemdesign.personalassistant.broker;

import io.temporal.activity.ActivityInterface;
import io.temporal.activity.ActivityMethod;

/** The executor ({@link BrokerExecutor}), on the trusted task queue {@code broker}. */
@ActivityInterface
public interface BrokerActivities {

    String TASK_QUEUE = "broker";

    /** Executes an APPROVED action; returns it settled (DONE, FAILED or UNKNOWN), or as found if not APPROVED. */
    @ActivityMethod
    ActionView execute(String actionId);
}
