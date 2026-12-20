package com.agenticsystemdesign.routing.web;

import com.agenticsystemdesign.routing.centre.Booking;
import com.agenticsystemdesign.routing.centre.CentreDesk;
import com.agenticsystemdesign.routing.desk.DeskReply;
import com.agenticsystemdesign.routing.desk.FrontDesk;
import com.agenticsystemdesign.routing.report.ReportRunner;
import com.agenticsystemdesign.routing.report.RoutingReport;
import com.agenticsystemdesign.routing.route.RouteRegistry;
import com.agenticsystemdesign.routing.run.Runs;
import java.util.List;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The help desk over HTTP. There is no sign-in: the member's id is taken from the request (a laptop gap). */
@RestController
class DeskController {

    private static final int MAX_MESSAGE = 2_000;

    /**
     * @param choice    the route a member picked after a question, sent with the same message again
     * @param forced    true for the baseline without the pattern
     * @param budgetUsd lowers this run's budget; it can't raise it
     */
    record Ask(String member, String message, String choice, Boolean forced, Double budgetUsd) { }

    record RouteView(String id, String label, List<ToolView> tools, boolean think) { }

    record ToolView(String name, boolean writes) { }

    private final FrontDesk frontDesk;
    private final RouteRegistry registry;
    private final CentreDesk desk;
    private final ReportRunner reports;
    private final Runs runs;

    DeskController(FrontDesk frontDesk, RouteRegistry registry, CentreDesk desk, ReportRunner reports, Runs runs) {
        this.frontDesk = frontDesk;
        this.registry = registry;
        this.desk = desk;
        this.reports = reports;
        this.runs = runs;
    }

    @PostMapping("/ask")
    DeskReply ask(@RequestBody Ask ask) {
        require(ask.member() != null && !ask.member().isBlank(), "member is missing");
        require(ask.message() != null && !ask.message().isBlank(), "message is missing");
        require(ask.message().length() <= MAX_MESSAGE, "message is longer than " + MAX_MESSAGE + " characters");
        return frontDesk.answer(runs.start(ask.budgetUsd(), null), ask.member(), ask.message(), ask.choice(),
                Boolean.TRUE.equals(ask.forced()));
    }

    @GetMapping("/routes")
    List<RouteView> routes() {
        return registry.all().stream().map(route -> new RouteView(route.id(), route.label(),
                route.tools().stream().map(tool -> new ToolView(tool.name(), tool.writes())).toList(),
                route.think())).toList();
    }

    @GetMapping("/bookings")
    List<Booking> bookings(@RequestParam String member) {
        return desk.bookings(member);
    }

    @PostMapping("/report")
    RoutingReport report(@RequestParam String split, @RequestParam(defaultValue = "false") boolean forced) {
        return reports.run(ReportRunner.Split.valueOf(split.toUpperCase(Locale.ROOT)), forced);
    }

    @PostMapping("/demo/reset")
    void reset() {
        desk.reset();
    }

    private static void require(boolean holds, String otherwise) {
        if (!holds) {
            throw new IllegalArgumentException(otherwise);
        }
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail badRequest(IllegalArgumentException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }
}
