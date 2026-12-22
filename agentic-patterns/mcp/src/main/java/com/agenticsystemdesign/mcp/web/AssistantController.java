package com.agenticsystemdesign.mcp.web;

import com.agenticsystemdesign.mcp.agent.AgentLoop;
import com.agenticsystemdesign.mcp.agent.AgentReply;
import com.agenticsystemdesign.mcp.host.Approvals;
import com.agenticsystemdesign.mcp.host.ToolCard;
import com.agenticsystemdesign.mcp.run.Runs;
import java.util.NoSuchElementException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * The assistant over HTTP. There is no sign-in: whoever can reach it on this machine can approve a tool (a laptop gap).
 * Every request that changes something takes JSON only, and {@link LocalOnly} turns away requests for other host names.
 */
@RestController
class AssistantController {

    private static final int MAX_QUESTION = 2_000;

    /**
     * @param byName    true for the side without the pattern
     * @param budgetUsd lowers this run's budget; it can't raise it
     */
    record Ask(String question, Boolean byName, Double budgetUsd) { }

    record Approve(String fingerprint) { }

    private final AgentLoop agent;
    private final Approvals approvals;
    private final Runs runs;

    AssistantController(AgentLoop agent, Approvals approvals, Runs runs) {
        this.agent = agent;
        this.approvals = approvals;
        this.runs = runs;
    }

    @PostMapping(path = "/ask", consumes = MediaType.APPLICATION_JSON_VALUE)
    AgentReply ask(@RequestBody Ask ask) {
        if (ask.question() == null || ask.question().isBlank() || ask.question().length() > MAX_QUESTION) {
            throw new IllegalArgumentException("question is missing, or longer than " + MAX_QUESTION + " characters");
        }
        return agent.ask(runs.start(ask.budgetUsd(), null), ask.question(), Boolean.TRUE.equals(ask.byName()));
    }

    /** Asks every server what it offers now, and compares that with what was approved. */
    @GetMapping("/tools")
    Approvals.Review tools() {
        return approvals.review();
    }

    /** The body names the definition that the person read, and nothing else. */
    @PostMapping(path = "/tools/approve", consumes = MediaType.APPLICATION_JSON_VALUE)
    ToolCard approve(@RequestBody Approve approve) {
        return approvals.approve(approve.fingerprint());
    }

    @PostMapping(path = "/demo/reset", consumes = MediaType.APPLICATION_JSON_VALUE)
    void reset() {
        approvals.reset();
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail badRequest(IllegalArgumentException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }

    @ExceptionHandler(NoSuchElementException.class)
    ProblemDetail notShown(NoSuchElementException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage());
    }
}
