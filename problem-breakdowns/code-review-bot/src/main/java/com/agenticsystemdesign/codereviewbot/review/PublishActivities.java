package com.agenticsystemdesign.codereviewbot.review;

import io.temporal.activity.ActivityInterface;

@ActivityInterface
public interface PublishActivities {

    /** Posts the review once and finishes it. Returns how it really ended: the head may have moved. */
    Outcome publish(String reviewId, Outcome outcome);
}
