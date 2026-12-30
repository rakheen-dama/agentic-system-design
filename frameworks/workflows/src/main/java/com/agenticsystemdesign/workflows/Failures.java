package com.agenticsystemdesign.workflows;

import com.agenticsystemdesign.workflows.metered.ModelFailure;
import com.agenticsystemdesign.workflows.metered.Run;
import dev.langchain4j.agentic.agent.ErrorContext;
import dev.langchain4j.agentic.agent.ErrorRecoveryResult;
import dev.langchain4j.guardrail.OutputGuardrailException;
import dev.langchain4j.service.output.OutputParsingException;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Why a step failed, if the model, a limit of the run or a gate is the reason. Never in the framework's words,
 * which can quote the provider; a gate's reason may name what the model answered. Anything else is a bug of
 * ours, and stays an exception.
 */
public final class Failures {

    private static final class FormFailed extends RuntimeException {
        FormFailed(String why) {
            super(why);
        }
    }

    private Failures() { }

    public static Optional<String> why(Throwable thrown) {
        for (Throwable t = thrown; t != null; t = t.getCause()) {
            if (t instanceof ModelFailure || t instanceof Run.LimitReached
                    || t instanceof FormFailed) {
                return Optional.of(t.getMessage());
            }
            // Without a result, the gate itself has a bug.
            if (t instanceof OutputGuardrailException refused && refused.result() != null) {
                return Optional.of(refused.result().failures().getFirst().message()); // what our gate said
            }
            if (t instanceof OutputParsingException) { // only where no gate of ours reads the reply
                return Optional.of("the reply isn't in the form that was asked for");
            }
        }
        return Optional.empty();
    }

    /**
     * Runs one of the tutorial's forms. Without our gates a slip of the model, such as null for a list, can end
     * in any exception. So here every exception is an outcome, with its class as the reason.
     */
    public static <T> T documented(Supplier<T> form) {
        try {
            return form.get();
        } catch (RuntimeException e) {
            Throwable root = e;
            while (root.getCause() != null) {
                root = root.getCause();
            }
            throw new FormFailed(why(e).orElse("it threw " + root.getClass().getSimpleName()));
        }
    }

    /** For the {@code errorHandler} of the outermost graph. Inside another graph it would never be asked. */
    public static ErrorRecoveryResult instead(ErrorContext failed, Function<String, Object> value) {
        return why(failed.exception()).map(why -> ErrorRecoveryResult.result(value.apply(why)))
                .orElseGet(ErrorRecoveryResult::throwException);
    }
}
