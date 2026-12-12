package com.agenticsystemdesign.llmfundamentals.web;

import java.io.IOException;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Failing a stream. Before any event is sent, the error goes through {@link ApiErrors} and the client gets the
 * usual status and problem body (402 budget, 429 steps, ...). After that the response is already committed as
 * text/event-stream with status 200, so the error has to travel as an {@code error} event instead.
 */
final class SseErrors {

    private SseErrors() { }

    static void fail(SseEmitter emitter, Exception e, boolean streamStarted) {
        if (!streamStarted) {
            emitter.completeWithError(e);
            return;
        }
        try {
            emitter.send(SseEmitter.event().name("error").data(ApiErrors.problemFor(e), MediaType.APPLICATION_JSON));
            emitter.complete();
        } catch (IOException | IllegalStateException clientGone) {
            emitter.completeWithError(e);
        }
    }
}
