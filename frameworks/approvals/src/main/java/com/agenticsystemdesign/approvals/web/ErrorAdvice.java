package com.agenticsystemdesign.approvals.web;

import com.agenticsystemdesign.approvals.Approvals;
import com.agenticsystemdesign.approvals.Conflict;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Every failure in our words: an exception's own text can hold SQL, or what a provider wrote. */
@RestControllerAdvice
class ErrorAdvice {

    private static final Logger LOG = LoggerFactory.getLogger(ErrorAdvice.class);

    @ExceptionHandler
    ProblemDetail say(Exception e) {
        return switch (e) {
            case Conflict refused -> problem(HttpStatus.CONFLICT, refused.getMessage());
            case HttpMessageNotReadableException unread ->
                    problem(HttpStatus.BAD_REQUEST, "this body can't be read: see the README for its fields");
            case ErrorResponse known -> known.getBody(); // ours, or Spring's: no such path, not JSON
            default -> {
                LOG.error("a request failed", e); // for whoever runs the app
                yield problem(HttpStatus.INTERNAL_SERVER_ERROR, Approvals.why(e));
            }
        };
    }

    private static ProblemDetail problem(HttpStatus status, String detail) {
        return ProblemDetail.forStatusAndDetail(status, detail);
    }
}
