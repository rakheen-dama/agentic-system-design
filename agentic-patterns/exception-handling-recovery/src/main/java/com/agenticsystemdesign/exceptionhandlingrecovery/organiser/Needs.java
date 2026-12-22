package com.agenticsystemdesign.exceptionhandlingrecovery.organiser;

import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Need;
import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Requirement;
import com.agenticsystemdesign.exceptionhandlingrecovery.run.TraceEvent;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What the model read in a request about one need, and what asking cost. It crosses the workflow boundary, so it holds
 * plain values only.
 *
 * @param ticked the requirements it ticked, each with the words it says it read that in. Those are only a claim: the
 *               report checks them
 * @param failed there is no usable answer. {@code ticked} is then empty, which must not be read as "needs nothing"
 */
public record Needs(Need need, Map<Requirement, String> ticked, boolean failed, int calls, double costUsd,
                    List<TraceEvent> trace) {

    public Set<Requirement> required() {
        return ticked.keySet();
    }
}
