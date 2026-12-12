package com.agenticsystemdesign.agentsandharnesses.agent;

import com.agenticsystemdesign.agentsandharnesses.gateway.ModelGateway;
import com.agenticsystemdesign.agentsandharnesses.gateway.ModelRequest;
import com.agenticsystemdesign.agentsandharnesses.gateway.ModelResponse;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * A model call the harness stops waiting for at a deadline. It runs on its own virtual thread; if it finishes
 * later anyway, the gateway still records its cost.
 */
final class TimedCall {

    private TimedCall() { }

    static ModelResponse within(ModelGateway gateway, ModelRequest request, long ms) throws TimeoutException {
        if (ms <= 0) {
            throw new TimeoutException("no time left"); // never start a call after the deadline
        }
        CompletableFuture<ModelResponse> result = new CompletableFuture<>();
        Thread call = Thread.ofVirtual().start(() -> {
            try {
                result.complete(gateway.complete(request));
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        });
        try {
            return result.get(ms, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            call.interrupt();
            throw e;
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RuntimeException r) {
                throw r;
            }
            throw new IllegalStateException(e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            call.interrupt();
            throw new IllegalStateException("interrupted while waiting for the model", e);
        }
    }
}
