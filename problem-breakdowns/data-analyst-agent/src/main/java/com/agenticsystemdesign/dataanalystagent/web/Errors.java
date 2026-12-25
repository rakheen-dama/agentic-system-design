package com.agenticsystemdesign.dataanalystagent.web;

import com.agenticsystemdesign.dataanalystagent.gate.GateException;
import com.agenticsystemdesign.dataanalystagent.gateway.ModelException;
import com.agenticsystemdesign.dataanalystagent.run.LimitException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** An outage is no answer. It is said as such, and the question stays as it was. */
@RestControllerAdvice
class Errors {

    @ExceptionHandler({ModelException.class, LimitException.class})
    ProblemDetail noModel(RuntimeException e) {
        return unavailable(e.getMessage());
    }

    @ExceptionHandler
    ProblemDetail noDatabase(GateException e) {
        return switch (e.kind()) {
            case BUSY, AWAY, TOO_SLOW -> unavailable(e.getMessage());
            case REFUSED, TOO_BIG -> throw e; // an agreed figure's SQL is ours: that is a bug
        };
    }

    /** Our own records can't be reached. */
    @ExceptionHandler
    ProblemDetail noRecords(DataAccessResourceFailureException e) {
        return unavailable("the database can't be reached");
    }

    private static ProblemDetail unavailable(String why) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, why);
    }
}
