package com.agenticsystemdesign.exceptionhandlingrecovery.plan;

import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Answer;
import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Entry;
import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Need;
import com.agenticsystemdesign.exceptionhandlingrecovery.booking.PlanRequest;
import com.agenticsystemdesign.exceptionhandlingrecovery.organiser.Needs;
import io.temporal.activity.ActivityInterface;

/**
 * Everything a plan does outside itself, one call each. {@code book} and {@code cancel} take a ledger entry, not a
 * supplier's name, so there is something to undo before there is anything to send.
 */
@ActivityInterface
public interface PlanActivities {

    Needs read(Need need, PlanRequest request, Spend.Slice slice);

    Answer book(Entry entry, PlanRequest request);

    Answer cancel(Entry entry);
}
