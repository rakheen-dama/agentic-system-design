package com.agenticsystemdesign.dataanalystagent.web;

import com.agenticsystemdesign.dataanalystagent.gate.GateException;
import com.agenticsystemdesign.dataanalystagent.gateway.ModelException;
import com.agenticsystemdesign.dataanalystagent.read.AlreadyChosen;
import com.agenticsystemdesign.dataanalystagent.run.LimitException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** An outage is no answer, and is said as such. The person can pick again, unless our own records are away too. */
@RestControllerAdvice
class Errors {

    @ExceptionHandler
    ProblemDetail noModel(ModelException e) {
        boolean retry = e.kind() != ModelException.Kind.REJECTED;
        return ProblemDetail.forStatusAndDetail(retry ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.BAD_GATEWAY,
                e.getMessage());
    }

    @ExceptionHandler
    ProblemDetail noBudget(LimitException e) {
        return unavailable(e.getMessage());
    }

    @ExceptionHandler
    ProblemDetail chosen(AlreadyChosen e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage());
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
