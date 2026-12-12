package com.agenticsystemdesign.contextengineering.web;

import com.agenticsystemdesign.contextengineering.budget.BudgetExceededException;
import com.agenticsystemdesign.contextengineering.budget.StepLimitExceededException;
import com.agenticsystemdesign.contextengineering.gateway.ModelUnavailableException;
import com.agenticsystemdesign.contextengineering.tokens.ContextOverflowException;
import java.util.NoSuchElementException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Each limit the module enforces gets its own status, so a demo shows which component stopped the call. */
@RestControllerAdvice
class ApiErrors {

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
        p.setProperty("estimatedInputTokens", e.inputTokens());
        p.setProperty("reservedOutputTokens", e.outputTokens());
        p.setProperty("window", e.window());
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

    private static ProblemDetail problem(HttpStatus status, String type, String detail) {
        ProblemDetail p = ProblemDetail.forStatusAndDetail(status, detail);
        p.setTitle(type);
        return p;
    }
}
