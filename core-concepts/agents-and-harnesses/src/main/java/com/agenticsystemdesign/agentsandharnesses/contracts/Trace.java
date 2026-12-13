package com.agenticsystemdesign.agentsandharnesses.contracts;

import java.util.List;

/** Port: the metering log behind the evals and the cost numbers (trace_events). Production: OpenTelemetry export. */
public interface Trace {

    void record(TraceEvent event);

    /** A run's events in the order they were recorded. */
    List<TraceEvent> events(String runId);
}
