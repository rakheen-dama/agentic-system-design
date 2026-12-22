package com.agenticsystemdesign.guardrails.guard;

import com.agenticsystemdesign.guardrails.gateway.ModelAdapter;
import com.agenticsystemdesign.guardrails.gateway.ModelException;
import com.agenticsystemdesign.guardrails.gateway.ModelRequest;
import com.agenticsystemdesign.guardrails.gateway.ModelResponse;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/**
 * Stands between the gateway and the model, and keeps other people's words out of the log and the trace. The gateway
 * records a failure's message, and a provider's error can quote the mail it choked on. What passes is our own adapter's
 * opening words, such as "Ollama returned 500", and the type of the exception behind it, if there was one.
 */
@Component
@Primary
class QuietErrors implements ModelAdapter {

    private final ModelAdapter model;

    QuietErrors(@Qualifier("modelAdapter") ModelAdapter model) {
        this.model = model;
    }

    @Override
    public ModelResponse complete(ModelRequest request) {
        try {
            return model.complete(request);
        } catch (ModelException e) {
            // Without its cause: that one's text can quote the answer, or the URL.
            throw new ModelException(e.kind(), withoutQuotes(e), null);
        }
    }

    /** The adapter puts whatever it quotes after a colon. */
    private static String withoutQuotes(ModelException e) {
        String ours = e.getMessage().split(":", 2)[0];
        Throwable cause = e.getCause() != null && e.getCause().getCause() != null ? e.getCause().getCause()
                : e.getCause();
        return cause == null ? ours : ours + " (" + cause.getClass().getSimpleName() + ")";
    }

    @Override
    public String model() {
        return model.model();
    }
}
