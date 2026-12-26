package com.agenticsystemdesign.memory.web;

import com.agenticsystemdesign.memory.gateway.ModelException;
import com.agenticsystemdesign.memory.log.Refused;
import com.agenticsystemdesign.memory.run.LimitException;
import java.time.format.DateTimeParseException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Why something wasn't done, without a word of what a customer wrote. */
@RestControllerAdvice
class Problems {

    private static final Pattern CONSTRAINT = Pattern.compile("constraint \"(\\w+)\"");

    @ExceptionHandler
    ProblemDetail refused(Refused e) {
        return problem(switch (e.kind()) {
            case BAD_REQUEST -> HttpStatus.BAD_REQUEST;
            case NOT_FOUND -> HttpStatus.NOT_FOUND;
            case CONFLICT -> HttpStatus.CONFLICT;
        }, e.getMessage());
    }

    @ExceptionHandler
    ProblemDetail notADate(DateTimeParseException e) {
        return problem(HttpStatus.BAD_REQUEST, "a time looks like 2026-12-01T15:00:00Z, a day like 2026-12-01");
    }

    /** The database has the last word: it says which rule was broken, and never quotes the row. */
    @ExceptionHandler
    ProblemDetail refusedByTheDatabase(DataIntegrityViolationException e) {
        Matcher constraint = CONSTRAINT.matcher(String.valueOf(e.getMostSpecificCause().getMessage()));
        return problem(HttpStatus.CONFLICT, "the database refuses it"
                + (constraint.find() ? ": " + constraint.group(1) : ""));
    }

    /** No model, or no budget left for one. What was read so far is filed; asking again carries on. */
    @ExceptionHandler({ModelException.class, LimitException.class})
    ProblemDetail noAnswer(RuntimeException e) {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
    }

    private static ProblemDetail problem(HttpStatus status, String why) {
        return ProblemDetail.forStatusAndDetail(status, why);
    }
}
