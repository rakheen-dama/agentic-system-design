package com.agenticsystemdesign.exceptionhandlingrecovery.plan;

import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Entry;
import com.agenticsystemdesign.exceptionhandlingrecovery.run.TraceEvent;
import java.util.List;

/**
 * A plan as it stands now.
 *
 * @param status  {@code WORKING}, or how it ended
 * @param report  null while it works
 * @param costUsd what its questions cost, the one being asked now at its highest
 */
public record PlanView(String status, ClosingReport report, List<Entry> entries, int calls, double costUsd,
                       List<TraceEvent> trace) { }
