package com.agenticsystemdesign.a2a.caterer.a2a;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.Flow;
import org.a2aproject.sdk.jsonrpc.common.wrappers.A2AResponse;
import org.a2aproject.sdk.server.ServerCallContext;
import org.a2aproject.sdk.server.util.sse.SseFormatter;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;

/**
 * Passes the SDK's events on as server-sent events, one at a time. A caller that hangs up is noticed when the next event
 * is written; the task goes on without it, as the protocol wants (3.5.2).
 */
final class SseRelay implements Flow.Subscriber<A2AResponse<?>> {

    /** Spring encodes every event with the charset of the response's content type. */
    private static final MediaType UTF_8_EVENTS = new MediaType(MediaType.TEXT_EVENT_STREAM, StandardCharsets.UTF_8);

    private final ResponseBodyEmitter emitter = new ResponseBodyEmitter(0L); // the task decides when it ends
    private final ServerCallContext context;
    private Flow.Subscription events;
    private long next;

    private SseRelay(ServerCallContext context) {
        this.context = context;
    }

    static ResponseEntity<ResponseBodyEmitter> relay(Flow.Publisher<? extends A2AResponse<?>> source,
                                                     ServerCallContext context) {
        SseRelay relay = new SseRelay(context);
        source.subscribe(relay);
        return ResponseEntity.ok().contentType(UTF_8_EVENTS).body(relay.emitter);
    }

    @Override
    public void onSubscribe(Flow.Subscription subscription) {
        events = subscription;
        emitter.onError(gone -> hangUp());
        events.request(1);
    }

    @Override
    public void onNext(A2AResponse<?> response) {
        try {
            emitter.send(SseFormatter.formatResponseAsSSE(response, next++));
            events.request(1);
        } catch (Exception gone) {
            hangUp();
        }
    }

    /** One lost connection can be reported twice; hanging up twice does no harm. */
    private void hangUp() {
        events.cancel();
        context.invokeEventConsumerCancelCallback();
    }

    @Override
    public void onError(Throwable error) {
        emitter.completeWithError(error);
    }

    @Override
    public void onComplete() {
        emitter.complete();
    }
}
