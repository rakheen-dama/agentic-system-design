package com.agenticsystemdesign.supportagent.cases;

import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Port (WP1): opens a case's SSE stream. Replays committed events after {@code lastEventId} (the event id is the seq),
 * then forwards live ones and reply deltas until the client goes away. Deltas carry no id: on reconnect the client
 * gets the committed message instead. Callers have already checked who may read the case.
 */
public interface CaseStreams {

    /**
     * @param lastEventId     the client's {@code Last-Event-ID}, or null for the whole history
     * @param includeInternal tool calls, results and compaction too (reps), or only what the customer sees
     */
    SseEmitter open(String caseId, Long lastEventId, boolean includeInternal);
}
