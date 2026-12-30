package com.agenticsystemdesign.workflows;

import com.agenticsystemdesign.workflows.metered.ModelFailure;
import com.agenticsystemdesign.workflows.metered.Run;
import dev.langchain4j.agentic.agent.ErrorContext;
import dev.langchain4j.agentic.agent.ErrorRecoveryResult;
import dev.langchain4j.guardrail.OutputGuardrailException;
import java.util.Optional;
import java.util.function.Function;

/**
 * Turns a failed step into a value, if the model, a limit of the run or a gate is the reason. Always in our own words:
 * the framework's exceptions can quote the model. Anything else is a bug, and stays an exception.
 */
public final class Failures {

    private Failures() { }

    /** For the {@code errorHandler} of the outermost graph. Inside another graph it would never be asked. */
    public static ErrorRecoveryResult instead(ErrorContext failed, Function<String, Object> value) {
        return why(failed.exception()).map(why -> ErrorRecoveryResult.result(value.apply(why)))
                .orElseGet(ErrorRecoveryResult::throwException);
    }

    public static Optional<String> why(Throwable thrown) {
        for (Throwable t = thrown; t != null; t = t.getCause()) {
            if (t instanceof ModelFailure || t instanceof Run.LimitReached) {
                return Optional.of(t.getMessage());
            }
            if (t instanceof OutputGuardrailException refused) {
                return Optional.of(refused.result().failures().getFirst().message()); // what our gate said
            }
        }
        return Optional.empty();
    }
}
