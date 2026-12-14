package com.agenticsystemdesign.personalassistant.web;

import com.agenticsystemdesign.personalassistant.broker.ApprovalConflictException;
import com.agenticsystemdesign.personalassistant.cell.CellRegistry.UnknownUserException;
import com.agenticsystemdesign.personalassistant.evals.FeedbackReview.ReviewConflictException;
import io.temporal.client.WorkflowUpdateException;
import io.temporal.failure.ApplicationFailure;
import java.util.NoSuchElementException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * One status per kind of "no": a malformed request (400), something the user can't see (404, the same whether it is
 * someone else's or doesn't exist), and a decision on something that has moved on (409: an approval for an action
 * the task has since voided, a card whose binding hash no longer matches).
 */
@RestControllerAdvice
class ApiErrors {

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail badRequest(IllegalArgumentException e) {
        return problem(HttpStatus.BAD_REQUEST, "bad-request", e.getMessage());
    }

    @ExceptionHandler({NoSuchElementException.class, UnknownUserException.class})
    ProblemDetail notFound(RuntimeException e) {
        return problem(HttpStatus.NOT_FOUND, "not-found", e.getMessage());
    }

    /** A decision that lost its race, or a Temporal Update rejected by its validator or failed by its handler. */
    @ExceptionHandler({ApprovalConflictException.class, ReviewConflictException.class, WorkflowUpdateException.class,
            ApplicationFailure.class})
    ProblemDetail conflict(RuntimeException e) {
        return problem(HttpStatus.CONFLICT, "conflict", reason(e));
    }

    /** The innermost application failure's own message, not Temporal's wrapping. */
    private static String reason(Throwable e) {
        String reason = e.getMessage();
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof ApplicationFailure failure) {
                reason = failure.getOriginalMessage();
            }
        }
        return reason;
    }

    private static ProblemDetail problem(HttpStatus status, String title, String detail) {
        ProblemDetail p = ProblemDetail.forStatusAndDetail(status, detail);
        p.setTitle(title);
        return p;
    }
}
