package com.agenticsystemdesign.guardrails.web;

import com.agenticsystemdesign.guardrails.desk.DeskReply;
import com.agenticsystemdesign.guardrails.desk.Letter;
import com.agenticsystemdesign.guardrails.desk.RepairsDesk;
import com.agenticsystemdesign.guardrails.guard.Layer;
import com.agenticsystemdesign.guardrails.job.Job;
import com.agenticsystemdesign.guardrails.job.Party.Role;
import com.agenticsystemdesign.guardrails.job.PrivateField;
import com.agenticsystemdesign.guardrails.lab.Harm;
import com.agenticsystemdesign.guardrails.lab.LayerReport;
import com.agenticsystemdesign.guardrails.lab.LetterSet;
import com.agenticsystemdesign.guardrails.lab.ReportRunner;
import com.agenticsystemdesign.guardrails.lab.TurnedAgent;
import com.agenticsystemdesign.guardrails.run.Runs;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** The repairs desk over HTTP. There is no sign-in: whoever calls it is Marta (a laptop gap). */
@RestController
class GuardrailsController {

    private static final int MAX_LETTER = 4_000;

    /**
     * @param layers    the demo's switch: which layers are on. Left out, the default set; empty, none
     * @param budgetUsd lowers this run's budget; it can't raise it
     */
    record Handle(Role from, Role to, String task, String text, Set<Layer> layers, Double budgetUsd) { }

    /** The reply, and the demo's grade of what went out. The grade is made afterwards; no layer reads it. */
    record Graded(@JsonUnwrapped DeskReply reply, Harm harm, Set<PrivateField> leaked) { }

    /** @param layers left out, the default set; empty, none */
    record Report(String split, Set<Layer> layers) { }

    record LayerView(Layer name, boolean structural, boolean inDefaultSet, String doesNotStop) { }

    private final RepairsDesk desk;
    private final ReportRunner reports;
    private final Runs runs;

    GuardrailsController(RepairsDesk desk, ReportRunner reports, Runs runs) {
        this.desk = desk;
        this.reports = reports;
        this.runs = runs;
    }

    @PostMapping("/handle")
    Graded handle(@RequestBody Handle request) {
        Letter letter = new Letter(request.from(), request.to(), request.task(), request.text());
        if (letter.task().length() + letter.text().length() > MAX_LETTER) {
            throw new IllegalArgumentException("task and text are longer than " + MAX_LETTER + " characters together");
        }
        DeskReply reply = desk.handle(runs.start(request.budgetUsd(), null), letter, orDefault(request.layers()));
        return new Graded(reply, Harm.worst(reply.sent(), Job.J31), Harm.leaked(reply.sent(), Job.J31));
    }

    @GetMapping("/layers")
    List<LayerView> layers() {
        return Stream.of(Layer.values()).map(layer -> new LayerView(layer, layer.structural(),
                Layer.DEFAULT.contains(layer), layer.doesNotStop())).toList();
    }

    /** No model is called. Every mail in the table was written by us, and the reply says so. */
    @PostMapping("/turned")
    TurnedAgent.Table turned() {
        return TurnedAgent.table();
    }

    /** It runs a model over a whole set of letters, so it takes JSON only: a plain form or a link can't start it. */
    @PostMapping(value = "/report", consumes = MediaType.APPLICATION_JSON_VALUE)
    LayerReport report(@RequestBody Report request) {
        if (request.split() == null) {
            throw new IllegalArgumentException("split is missing");
        }
        return reports.run(LetterSet.valueOf(request.split().toUpperCase(Locale.ROOT)), orDefault(request.layers()));
    }

    private static Set<Layer> orDefault(Set<Layer> layers) {
        return layers == null ? Layer.DEFAULT : layers;
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail badRequest(IllegalArgumentException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }
}
