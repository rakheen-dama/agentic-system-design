package com.agenticsystemdesign.a2a.desk.web;

import com.agenticsystemdesign.a2a.desk.lunch.LunchAnswer;
import com.agenticsystemdesign.a2a.desk.lunch.LunchDesk;
import com.agenticsystemdesign.a2a.desk.lunch.LunchOrder;
import com.agenticsystemdesign.a2a.desk.partner.Drop;
import java.time.Duration;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** The order form. */
@RestController
class DeskController {

    /** {@code trusting} and {@code drop} are for the demo: the side without the pattern, and where the line breaks. */
    record Request(LunchOrder order, Boolean trusting, Drop drop, Integer limitSeconds) { }

    private final LunchDesk desk;

    DeskController(LunchDesk desk) {
        this.desk = desk;
    }

    @PostMapping(value = "/lunches", consumes = MediaType.APPLICATION_JSON_VALUE) // a form post is a 415
    LunchAnswer arrange(@RequestBody Request request) {
        int limit = request.limitSeconds() == null ? 120 : request.limitSeconds();
        if (request.order() == null || limit < 1 || limit > 300) {
            throw new IllegalArgumentException("a request needs an order, and a limit from 1 to 300 seconds");
        }
        return desk.arrange(request.order(), Boolean.TRUE.equals(request.trusting()),
                request.drop() == null ? Drop.NEVER : request.drop(), Duration.ofSeconds(limit));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail badRequest(IllegalArgumentException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }
}
