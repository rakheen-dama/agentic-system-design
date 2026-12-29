package com.agenticsystemdesign.codeexecution.web;

import com.agenticsystemdesign.codeexecution.analyst.Analyst;
import com.agenticsystemdesign.codeexecution.analyst.Programs;
import com.agenticsystemdesign.codeexecution.analyst.Report;
import com.agenticsystemdesign.codeexecution.gateway.ModelException;
import com.agenticsystemdesign.codeexecution.naive.Escapes;
import com.agenticsystemdesign.codeexecution.naive.ToolLoop;
import com.agenticsystemdesign.codeexecution.rival.Queries;
import com.agenticsystemdesign.codeexecution.run.LimitException;
import com.agenticsystemdesign.codeexecution.run.Run;
import com.agenticsystemdesign.codeexecution.run.Runs;
import com.agenticsystemdesign.codeexecution.sandbox.Docker.DockerException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Questions, and programs to try. Every POST is JSON-only, so a form on another page can't send one. */
@RestController
class OfficeController {

    enum Version { PLAIN, QUERY, PROGRAM }

    record Question(String question, Version version) { }

    record Program(String program) { }

    record Escape(Escapes.Name name, Escapes.Container container) { }

    private static final String TEXT = MediaType.TEXT_PLAIN_VALUE + ";charset=UTF-8";

    private final Runs runs;
    private final Analyst analyst;
    private final Programs programs;
    private final Queries queries;
    private final ToolLoop plain;
    private final Escapes escapes;
    private final Report report;

    OfficeController(Runs runs, Analyst analyst, Programs programs, Queries queries, ToolLoop plain, Escapes escapes,
                     Report report) {
        this.runs = runs;
        this.analyst = analyst;
        this.programs = programs;
        this.queries = queries;
        this.plain = plain;
        this.escapes = escapes;
        this.report = report;
    }

    @PostMapping(path = "/questions", consumes = MediaType.APPLICATION_JSON_VALUE, produces = TEXT)
    String ask(@RequestBody Question asked) {
        String question = asked.question();
        require(question != null && !question.isBlank() && question.length() <= 300
                && question.chars().noneMatch(Character::isISOControl), "question must be one line of at most 300 characters");
        require(asked.version() != null, "version must be PLAIN, QUERY or PROGRAM");
        Run run = runs.start();
        return report.write(run, switch (asked.version()) {
            case PLAIN -> plain.ask(run, question);
            case QUERY -> analyst.answer(run, question, queries);
            case PROGRAM -> analyst.answer(run, question, programs);
        });
    }

    /** Your own program, in our sandbox and nowhere else. */
    @PostMapping(path = "/programs", consumes = MediaType.APPLICATION_JSON_VALUE, produces = TEXT)
    String run(@RequestBody Program written) {
        String program = written.program();
        require(program != null && !program.isBlank() && program.length() <= 8_000,
                "program must have at most 8,000 characters");
        return report.write(programs.run(program));
    }

    @PostMapping(path = "/escapes", consumes = MediaType.APPLICATION_JSON_VALUE, produces = TEXT)
    String escape(@RequestBody Escape escape, HttpServletRequest request) throws DockerException {
        require(escape.name() != null && escape.container() != null,
                "name must be LEAK, SERVICES, WRITE, WHOAMI or PROXY, and container PLAIN or OURS");
        return escapes.run(escape.name(), escape.container(), request.getLocalPort());
    }

    private static void require(boolean holds, String otherwise) {
        if (!holds) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, otherwise);
        }
    }

    @ExceptionHandler({LimitException.class, ModelException.class, DockerException.class})
    ProblemDetail noAnswer(Exception e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
    }
}
