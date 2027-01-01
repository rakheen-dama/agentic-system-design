package com.agenticsystemdesign.deepresearchagent.web;

import com.agenticsystemdesign.deepresearchagent.gateway.ModelGateway;
import com.agenticsystemdesign.deepresearchagent.question.Asked;
import com.agenticsystemdesign.deepresearchagent.question.Proposer;
import com.agenticsystemdesign.deepresearchagent.question.Proposer.Proposal;
import com.agenticsystemdesign.deepresearchagent.run.Run;
import com.agenticsystemdesign.deepresearchagent.run.Runs;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 *  {@code POST /questions}: what could be asked. Nothing is stored and nothing is searched: a person settles
 * the list.
 */
@RestController
class QuestionController {

    record Request(String asks) { }

    record Proposed(List<Proposal> questions, String run) { }

    private final Proposer proposer;
    private final Runs runs;

    QuestionController(ModelGateway gateway, Runs runs) {
        this.proposer = new Proposer(gateway);
        this.runs = runs;
    }

    @PostMapping(path = "/questions", consumes = MediaType.APPLICATION_JSON_VALUE)
    Proposed propose(@RequestBody Request request) {
        Asked.checkAsks(request.asks());
        Run run = runs.start();
        return new Proposed(proposer.propose(request.asks(), run), run.id());
    }
}
