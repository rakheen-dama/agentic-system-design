package com.agenticsystemdesign.llmfundamentals.web;

import com.agenticsystemdesign.llmfundamentals.budget.BudgetExceededException;
import com.agenticsystemdesign.llmfundamentals.budget.StepLimitExceededException;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelUnavailableException;
import com.agenticsystemdesign.llmfundamentals.tokens.ContextBudget.ContextOverflowException;
import java.util.NoSuchElementException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Each limit the module enforces gets its own status, so a demo shows which component stopped the call. */
@RestControllerAdvice
class ApiErrors {

    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(ApiErrors.class);

    @ExceptionHandler(BudgetExceededException.class)
    ProblemDetail budget(BudgetExceededException e) {
        return problem(HttpStatus.PAYMENT_REQUIRED, "budget-exceeded", e.getMessage());
    }

    @ExceptionHandler(StepLimitExceededException.class)
    ProblemDetail steps(StepLimitExceededException e) {
        return problem(HttpStatus.TOO_MANY_REQUESTS, "step-limit", e.getMessage());
    }

    @ExceptionHandler(ContextOverflowException.class)
    ProblemDetail overflow(ContextOverflowException e) {
        ProblemDetail p = problem(HttpStatus.CONTENT_TOO_LARGE, "context-overflow", e.getMessage());
        p.setProperty("estimatedInputTokens", e.fit().estimatedInputTokens());
        p.setProperty("reservedOutputTokens", e.fit().reservedOutputTokens());
        p.setProperty("window", e.fit().window());
        return p;
    }

    @ExceptionHandler(ModelUnavailableException.class)
    ProblemDetail unavailable(ModelUnavailableException e) {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "model-unavailable", e.getMessage());
    }

    @ExceptionHandler(NoSuchElementException.class)
    ProblemDetail notFound(NoSuchElementException e) {
        return problem(HttpStatus.NOT_FOUND, "not-found", e.getMessage());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail badRequest(IllegalArgumentException e) {
        return problem(HttpStatus.BAD_REQUEST, "bad-request", e.getMessage());
    }

    /** The same mapping, for errors that can't go through a handler (a stream that has already started). */
    static ProblemDetail problemFor(Exception e) {
        ApiErrors errors = new ApiErrors();
        return switch (e) {
            case BudgetExceededException b -> errors.budget(b);
            case StepLimitExceededException s -> errors.steps(s);
            case ContextOverflowException c -> errors.overflow(c);
            case ModelUnavailableException m -> errors.unavailable(m);
            default -> {
                // An internal message can carry URLs, paths or provider details: log it, don't send it.
                LOG.error("unexpected error in a stream", e);
                yield problem(HttpStatus.INTERNAL_SERVER_ERROR, "error", "Unexpected error; see the server log.");
            }
        };
    }

    private static ProblemDetail problem(HttpStatus status, String type, String detail) {
        ProblemDetail p = ProblemDetail.forStatusAndDetail(status, detail);
        p.setTitle(type);
        return p;
    }
}
