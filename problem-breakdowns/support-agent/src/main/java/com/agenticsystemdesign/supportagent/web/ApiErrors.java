package com.agenticsystemdesign.supportagent.web;

import com.agenticsystemdesign.supportagent.conversation.CaseCommandRefused;
import io.temporal.client.WorkflowUpdateException;
import io.temporal.failure.ApplicationFailure;
import java.util.NoSuchElementException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * One status per kind of "no": a malformed request (400), a case or item the principal can't see (404, the same
 * whether it is someone else's or doesn't exist), and a command the case workflow refused (409: a stale binding hash,
 * an action no longer awaiting confirmation, a case a rep already owns).
 */
@RestControllerAdvice
class ApiErrors {

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail badRequest(IllegalArgumentException e) {
        return problem(HttpStatus.BAD_REQUEST, "bad-request", e.getMessage());
    }

    @ExceptionHandler(NoSuchElementException.class)
    ProblemDetail notFound(NoSuchElementException e) {
        return problem(HttpStatus.NOT_FOUND, "not-found", e.getMessage());
    }

    /** A Temporal Update rejected by its validator or failed by its handler, or a refusal from the service behind. */
    @ExceptionHandler({CaseCommandRefused.class, WorkflowUpdateException.class, ApplicationFailure.class,
            IllegalStateException.class})
    ProblemDetail refused(RuntimeException e) {
        return problem(HttpStatus.CONFLICT, "refused", reason(e));
    }

    /** The innermost application failure's own message ("binding hash does not match"), not Temporal's wrapping. */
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
