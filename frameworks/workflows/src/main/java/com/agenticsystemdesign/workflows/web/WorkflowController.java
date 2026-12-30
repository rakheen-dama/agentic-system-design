package com.agenticsystemdesign.workflows.web;

import com.agenticsystemdesign.workflows.Examples;
import com.agenticsystemdesign.workflows.Failures;
import com.agenticsystemdesign.workflows.chain.ChainGraph;
import com.agenticsystemdesign.workflows.chain.Exhibit;
import com.agenticsystemdesign.workflows.loop.NoticeGraph;
import com.agenticsystemdesign.workflows.metered.AgentProperties;
import com.agenticsystemdesign.workflows.metered.MeteredModel;
import com.agenticsystemdesign.workflows.metered.Run;
import com.agenticsystemdesign.workflows.metered.Runs;
import com.agenticsystemdesign.workflows.parallel.DocumentedReview;
import com.agenticsystemdesign.workflows.parallel.ReviewGraph;
import com.agenticsystemdesign.workflows.route.DocumentedRoute;
import com.agenticsystemdesign.workflows.route.Fits.Team;
import com.agenticsystemdesign.workflows.route.RouteGraph;
import com.agenticsystemdesign.workflows.web.BrokenServer.Fault;
import dev.langchain4j.model.chat.ChatModel;
import java.time.Duration;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** One endpoint for each workflow. Every POST is JSON-only, so a form on another page can't send one. */
@RestController
class WorkflowController {

    private static final String JSON = MediaType.APPLICATION_JSON_VALUE;
    private static final Duration SECTION_LIMIT = Duration.ofSeconds(20);
    private static final Duration CALL_LIMIT = Duration.ofSeconds(60);

    enum Form { LIST, RIVAL, TUTORIAL }

    /** @param choice the team that the member picked after a question, or null */
    record RouteRequest(String message, Team choice, Form form) { }

    record ChainRequest(String exhibit) { }

    /** @param form null for ours, or TUTORIAL */
    record ReviewRequest(Fault fault, Form form) { }

    record LoopRequest(String notice) { }

    record Reply(String run, Object answer) { }

    record RunView(Run.Totals totals, List<Run.Call> calls) { }

    private final ChatModel client;
    private final AgentProperties agent;
    private final Runs runs;

    WorkflowController(ChatModel client, AgentProperties agent, Runs runs) {
        this.client = client;
        this.agent = agent;
        this.runs = runs;
    }

    @PostMapping(path = "/route", consumes = JSON)
    Reply route(@RequestBody RouteRequest asked) {
        String message = asked.message();
        Form form = asked.form() == null ? Form.LIST : asked.form();
        require(message != null && !message.isBlank() && message.length() <= 500,
                "message must have 1 to 500 characters, and not only blanks");
        require(asked.choice() == null || form == Form.LIST, "only the form LIST takes a choice");
        return run(client, CALL_LIMIT, model -> switch (form) {
            case LIST -> RouteGraph.run(model, message, asked.choice());
            case RIVAL -> DocumentedRoute.run(DocumentedRoute.Rival.class, model, message);
            case TUTORIAL -> DocumentedRoute.run(DocumentedRoute.Tutorial.class, model, message);
        });
    }

    @PostMapping(path = "/chain", consumes = JSON)
    Reply chain(@RequestBody ChainRequest asked) {
        Exhibit exhibit = Examples.exhibit(asked.exhibit()).orElseThrow(unknown("exhibit"));
        return run(client, CALL_LIMIT, model -> ChainGraph.run(model, exhibit));
    }

    @PostMapping(path = "/parallel", consumes = JSON)
    Reply parallel(@RequestBody ReviewRequest asked) {
        require(asked.form() == null || asked.form() == Form.TUTORIAL, "form must be TUTORIAL, or left out");
        ChatModel server = asked.fault() == null ? client : new BrokenServer(client, asked.fault());
        return run(server, SECTION_LIMIT, model -> asked.form() == null
                ? ReviewGraph.run(model, Examples.CONTRACT)
                : Failures.documented(() -> DocumentedReview.run(model, Examples.CONTRACT, null)));
    }

    @PostMapping(path = "/loop", consumes = JSON)
    Reply loop(@RequestBody LoopRequest asked) {
        Examples.Draft draft = Examples.draft(asked.notice()).orElseThrow(unknown("notice"));
        return run(client, CALL_LIMIT, model -> NoticeGraph.run(model, draft.notice(), draft.first()));
    }

    /** What a run used of its limits, and its calls. Never a prompt. */
    @GetMapping("/runs/{id}")
    RunView run(@PathVariable String id) {
        Run run = runs.find(id).orElseThrow(unknown("run"));
        return new RunView(run.totals(), run.trace());
    }

    /** Our graphs always end with an answer. The tutorial's can throw, and then only the run's id is left. */
    private Reply run(ChatModel server, Duration callLimit, Function<MeteredModel, Object> graph) {
        Run run = runs.start();
        try {
            MeteredModel model = new MeteredModel(server, run, agent.model().price(), callLimit);
            return new Reply(run.id(), graph.apply(model));
        } catch (RuntimeException e) { // a bug of ours goes on as it is
            ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
                    Failures.why(e).orElseThrow(() -> e));
            problem.setProperty("run", run.id());
            throw new ErrorResponseException(HttpStatus.SERVICE_UNAVAILABLE, problem, null);
        }
    }

    private static void require(boolean holds, String otherwise) {
        if (!holds) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, otherwise);
        }
    }

    private static Supplier<ResponseStatusException> unknown(String what) {
        return () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "there is no such " + what);
    }
}
