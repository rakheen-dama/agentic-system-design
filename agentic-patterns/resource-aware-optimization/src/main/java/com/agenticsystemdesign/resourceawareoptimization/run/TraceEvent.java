package com.agenticsystemdesign.resourceawareoptimization.run;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** One thing that happened in a run: a model call, or a step of the module's own, such as a decision or a tool call. */
public record TraceEvent(Instant at, String kind, Map<String, Object> data) {

    public TraceEvent {
        data = Collections.unmodifiableMap(new LinkedHashMap<>(data)); // keeps the order it was written in
    }
}
