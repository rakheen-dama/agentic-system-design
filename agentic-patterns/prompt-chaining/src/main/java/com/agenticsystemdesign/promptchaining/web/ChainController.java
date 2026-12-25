package com.agenticsystemdesign.promptchaining.web;

import com.agenticsystemdesign.promptchaining.chain.Chain;
import com.agenticsystemdesign.promptchaining.chain.ChainRecord;
import com.agenticsystemdesign.promptchaining.chain.ChainReport;
import com.agenticsystemdesign.promptchaining.chain.Chains;
import com.agenticsystemdesign.promptchaining.chain.UngatedChain;
import com.agenticsystemdesign.promptchaining.check.CheckedFacts;
import com.agenticsystemdesign.promptchaining.check.FactSheet;
import com.agenticsystemdesign.promptchaining.check.TextKind;
import com.agenticsystemdesign.promptchaining.check.UncheckedAnswer;
import com.agenticsystemdesign.promptchaining.exhibit.Exhibit;
import com.agenticsystemdesign.promptchaining.exhibit.Exhibits;
import com.agenticsystemdesign.promptchaining.exhibit.Maker;
import com.agenticsystemdesign.promptchaining.exhibit.MakersFile;
import com.agenticsystemdesign.promptchaining.gateway.ModelException;
import com.agenticsystemdesign.promptchaining.naive.OnePrompt;
import com.agenticsystemdesign.promptchaining.run.LimitException;
import com.agenticsystemdesign.promptchaining.run.Run;
import com.agenticsystemdesign.promptchaining.run.Runs;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** The chain, and the two versions without gates. Every POST is JSON-only, so a form on another page can't send one. */
@RestController
class ChainController {

    enum Mode { ONE_PROMPT, UNGATED }

    record ExhibitView(Exhibit exhibit, List<Maker> makers) { }

    record ComparisonRequest(String exhibit, Mode mode) { }

    /** @param factsGate what the gate would have said about the facts; empty if they would have passed */
    record Comparison(String runId, FactSheet facts, Map<TextKind, String> texts, List<String> factsGate) { }

    record ChainRequest(String exhibit, Integer maxSteps) { }

    record ResumeRequest(List<String> notes) { }

    private final Exhibits exhibits;
    private final MakersFile makers;
    private final Runs runs;
    private final OnePrompt onePrompt;
    private final UngatedChain ungated;
    private final Chain chain;
    private final Chains chains;

    ChainController(Exhibits exhibits, MakersFile makers, Runs runs, OnePrompt onePrompt, UngatedChain ungated,
                    Chain chain, Chains chains) {
        this.exhibits = exhibits;
        this.makers = makers;
        this.runs = runs;
        this.onePrompt = onePrompt;
        this.ungated = ungated;
        this.chain = chain;
        this.chains = chains;
    }

    @GetMapping("/exhibits/{id}")
    ExhibitView exhibit(@PathVariable String id) {
        Exhibit exhibit = findExhibit(id);
        return new ExhibitView(exhibit, makers.mentionedIn(exhibit.notes()));
    }

    @PostMapping(path = "/comparisons", consumes = MediaType.APPLICATION_JSON_VALUE)
    Comparison compare(@RequestBody ComparisonRequest request) {
        Exhibit exhibit = findExhibit(request.exhibit());
        if (request.mode() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "mode must be ONE_PROMPT or UNGATED");
        }
        Run run = runs.start();
        UncheckedAnswer answer = request.mode() == Mode.ONE_PROMPT ? onePrompt.run(run, exhibit)
                : ungated.run(run, exhibit);
        return new Comparison(run.id(), answer.facts(), answer.texts(),
                CheckedFacts.check(exhibit, makers, answer.factsReply()).reasons());
    }

    @PostMapping(path = "/chains", consumes = MediaType.APPLICATION_JSON_VALUE)
    ChainReport start(@RequestBody ChainRequest request) {
        Exhibit exhibit = findExhibit(request.exhibit());
        Run run;
        try {
            run = runs.start(null, request.maxSteps());
        } catch (IllegalArgumentException e) { // a step limit of 0 or less
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
        return chain.run(run, chains.start(exhibit), null);
    }

    @PostMapping(path = "/chains/{id}/resume", consumes = MediaType.APPLICATION_JSON_VALUE)
    ChainReport resume(@PathVariable String id, @RequestBody ResumeRequest request) {
        ChainRecord record = findChain(id);
        List<String> notes = request.notes();
        if (notes != null && (notes.isEmpty() || notes.stream().anyMatch(note -> note == null || note.isBlank()))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "notes must be texts, none of them empty");
        }
        return chain.run(runs.start(), record, notes);
    }

    @GetMapping("/chains/{id}")
    ChainReport chain(@PathVariable String id) {
        return findChain(id).report();
    }

    private Exhibit findExhibit(String id) {
        if (id == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "exhibit is missing");
        }
        return exhibits.find(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "no exhibit " + id));
    }

    private ChainRecord findChain(String id) {
        return chains.find(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "no chain " + id));
    }

    /** Only the comparisons end here: the chain turns a limit or an outage into a stop with a reason. */
    @ExceptionHandler({LimitException.class, ModelException.class})
    ProblemDetail noAnswer(RuntimeException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
    }
}
